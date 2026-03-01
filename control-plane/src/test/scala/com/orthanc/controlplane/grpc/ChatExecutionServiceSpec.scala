package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.repository.{
  AgentRepository,
  AgentRoleRepository,
  AiCredentialRepository,
  AiProviderRepository,
  ConversationMessageRepository,
  ConversationRepository
}
import com.orthanc.controlplane.service.{ChatNodeManager, ChatStreamManager}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import com.orthanc.uruk.v1.*
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import org.apache.pekko.grpc.scaladsl.{Metadata, MetadataEntry}
import org.apache.pekko.http.scaladsl.model.sse.ServerSentEvent
import org.apache.pekko.util.ByteString
import org.apache.pekko.stream.{Materializer, OverflowStrategy}
import org.apache.pekko.stream.scaladsl.{Sink, Source, SourceQueueWithComplete}
import scalikejdbc.*

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*

class ChatExecutionServiceSpec extends PostgresSpec:

  private implicit var system: ActorSystem[Nothing] = _
  private implicit var ec: ExecutionContext = _
  private implicit var mat: Materializer = _

  private val messageRepository = ConversationMessageRepository()
  private val conversationRepository = ConversationRepository()
  private val agentRoleRepository = AgentRoleRepository()
  private val agentRepository = AgentRepository()
  private val aiCredentialRepository = AiCredentialRepository()
  private val aiProviderRepository = AiProviderRepository()

  private var chatNodeManager: ChatNodeManager = _
  private var chatStreamManager: ChatStreamManager = _
  private var activeConversations: ConcurrentHashMap.KeySetView[UUID, java.lang.Boolean] = _
  private var service: ChatExecutionServiceImpl = _

  private val emptyMetadata: Metadata = new Metadata:
    override val raw: Option[io.grpc.Metadata] = Some(new io.grpc.Metadata())
    def getText(key: String): Option[String] = None
    def getBinary(key: String): Option[ByteString] = None
    def asMap: Map[String, List[MetadataEntry]] = Map.empty
    def asList: List[(String, MetadataEntry)] = List.empty

  override def beforeAll(): Unit =
    super.beforeAll()
    system = ActorSystem(Behaviors.empty, "chat-exec-test")
    ec = system.executionContext
    mat = Materializer(system)

  override def afterAll(): Unit =
    system.terminate()
    Await.result(system.whenTerminated, 10.seconds)
    super.afterAll()

  override def beforeEach(): Unit =
    super.beforeEach()
    chatNodeManager = ChatNodeManager()
    chatStreamManager = ChatStreamManager()
    activeConversations = ConcurrentHashMap.newKeySet[UUID]()
    service = ChatExecutionServiceImpl(
      chatNodeManager, chatStreamManager, messageRepository, activeConversations
    )

  /** Wait for an async condition with timeout. */
  private def awaitCondition(msg: String, maxWait: Long = 2000)(condition: => Boolean): Unit =
    val deadline = System.currentTimeMillis() + maxWait
    while !condition && System.currentTimeMillis() < deadline do
      Thread.sleep(50)
    withClue(s"Condition not met within ${maxWait}ms: $msg") {
      condition shouldBe true
    }

  /** Set up account + tenant + project in the database. */
  private def setupProject(): (UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val projectId = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"ChatExec Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"ChatExec Proj $suffix")
      project.id
    }
    (accountId, projectId)

  /** Creates role + credential + provider + agent + conversation. Returns (agentId, conversationId). */
  private def setupAgentAndConversation(projectId: UUID, accountId: UUID, roleName: String, personaName: String): (UUID, UUID) =
    DB.autoCommit { implicit session =>
      val role = agentRoleRepository.insert(projectId, roleName, Some(s"Test $roleName"), accountId)
      val cred = aiCredentialRepository.insert(projectId, "test-cred", "ollama", "http://localhost:11434", None, accountId)
      val provider = aiProviderRepository.insert(projectId, "test-provider", cred.id, Some("llama2"), accountId)
      val agent = agentRepository.insert(projectId, role.id, provider.id, personaName, accountId)
      val conv = conversationRepository.findOrCreate(projectId, agent.id, accountId)
      (agent.id, conv.id)
    }

  /** Create metadata with peer certificate identity headers. */
  private def metadataWithPeerIdentity(nodeId: UUID, projectId: UUID): Metadata =
    val headers = Map(
      "x-peer-node-id" -> nodeId.toString,
      "x-peer-project-id" -> projectId.toString
    )
    new Metadata:
      override val raw: Option[io.grpc.Metadata] = Some(new io.grpc.Metadata())
      def getText(key: String): Option[String] = headers.get(key)
      def getBinary(key: String): Option[ByteString] = None
      def asMap: Map[String, List[MetadataEntry]] = Map.empty
      def asList: List[(String, MetadataEntry)] = List.empty

  /** Open a bidirectional chat channel with controllable input. */
  private def openChannel(md: Metadata = emptyMetadata): (
    SourceQueueWithComplete[NodeChatEvent],
    scala.concurrent.Future[Seq[ControlPlaneChatEvent]]
  ) =
    val (inQueue, inSource) = Source
      .queue[NodeChatEvent](64, OverflowStrategy.dropHead)
      .preMaterialize()
    val out = service.chatChannel(inSource, md)
    val outFuture = out.runWith(Sink.seq)
    (inQueue, outFuture)

  /** Send NodeReady and wait for registration. */
  private def sendNodeReady(
    queue: SourceQueueWithComplete[NodeChatEvent],
    nodeId: UUID,
    projectId: UUID
  ): Unit =
    queue.offer(NodeChatEvent(
      event = NodeChatEvent.Event.Ready(NodeReady(nodeId.toString, projectId.toString))
    ))
    awaitCondition("node registered")(chatNodeManager.hasConnectedNodes(projectId))

  /** Create a ChatTaskAssignment proto. */
  private def createAssignment(taskId: UUID, conversationId: UUID): ChatTaskAssignment =
    ChatTaskAssignment(
      taskId = taskId.toString,
      conversationId = conversationId.toString,
      providerType = "ollama",
      endpointUrl = "http://localhost:11434",
      model = "llama2",
      systemPrompt = "You are a test assistant.",
      messages = Seq(ConversationMessage("user", "hello"))
    )

  /** Subscribe to SSE events for a project/agent. */
  private def subscribeSSE(projectId: UUID, agentId: UUID): java.util.concurrent.CopyOnWriteArrayList[ServerSentEvent] =
    val events = new java.util.concurrent.CopyOnWriteArrayList[ServerSentEvent]()
    val (source, _) = chatStreamManager.subscribe(projectId, agentId)
    source.runForeach(e => events.add(e))
    events

  "ChatExecutionServiceImpl" should {

    "register node on NodeReady event" in {
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val (inQueue, outFuture) = openChannel()

      chatNodeManager.hasConnectedNodes(projectId) shouldBe false

      sendNodeReady(inQueue, nodeId, projectId)

      chatNodeManager.hasConnectedNodes(projectId) shouldBe true

      inQueue.complete()
      Await.result(outFuture, 3.seconds)
    }

    "unregister node on stream close" in {
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val (inQueue, outFuture) = openChannel()

      sendNodeReady(inQueue, nodeId, projectId)
      chatNodeManager.hasConnectedNodes(projectId) shouldBe true

      inQueue.complete()
      Await.result(outFuture, 3.seconds)

      awaitCondition("node unregistered")(!chatNodeManager.hasConnectedNodes(projectId))
    }

    "relay ChatToken to SSE subscribers" in {
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val agentId = UUID.randomUUID()
      val taskId = UUID.randomUUID()
      val conversationId = UUID.randomUUID()

      val (inQueue, outFuture) = openChannel()
      sendNodeReady(inQueue, nodeId, projectId)

      val sseEvents = subscribeSSE(projectId, agentId)

      chatNodeManager.assignTask(projectId, agentId, "Agent", taskId, createAssignment(taskId, conversationId))

      inQueue.offer(NodeChatEvent(
        taskId = taskId.toString,
        event = NodeChatEvent.Event.Token(ChatToken("Hello"))
      ))

      awaitCondition("token SSE published")(sseEvents.asScala.exists(_.eventType.contains("token")))

      val tokenEvent = sseEvents.asScala.find(_.eventType.contains("token")).get
      tokenEvent.data should include("Hello")

      inQueue.complete()
      Await.result(outFuture, 3.seconds)
    }

    "persist agent message and publish SSE on ChatComplete" in {
      val (accountId, projectId) = setupProject()
      val nodeId = UUID.randomUUID()
      val taskId = UUID.randomUUID()

      val (agentId, conversationId) = setupAgentAndConversation(projectId, accountId, "analyst", "Alice")

      val (inQueue, outFuture) = openChannel()
      sendNodeReady(inQueue, nodeId, projectId)

      val sseEvents = subscribeSSE(projectId, agentId)
      activeConversations.add(conversationId)

      chatNodeManager.assignTask(projectId, agentId, "analyst", taskId, createAssignment(taskId, conversationId))

      inQueue.offer(NodeChatEvent(
        taskId = taskId.toString,
        event = NodeChatEvent.Event.Complete(ChatComplete("I am the agent response."))
      ))

      awaitCondition("message SSE published")(sseEvents.asScala.exists(_.eventType.contains("message")))

      // Verify message persisted in DB
      val messages = DB.readOnly { implicit session =>
        sql"SELECT sender_type, content FROM conversation_messages WHERE conversation_id = ${conversationId}::uuid"
          .map(rs => (rs.string("sender_type"), rs.string("content")))
          .list.apply()
      }
      messages should have length 1
      messages.head._1 shouldBe "agent"
      messages.head._2 shouldBe "I am the agent response."

      // Verify SSE event data
      val msgEvent = sseEvents.asScala.find(_.eventType.contains("message")).get
      msgEvent.data should include("I am the agent response.")

      // Verify concurrency guard released (FR-011)
      activeConversations.contains(conversationId) shouldBe false

      // Verify task removed from tracking
      chatNodeManager.getActiveTask(taskId) shouldBe None

      inQueue.complete()
      Await.result(outFuture, 3.seconds)
    }

    "publish error SSE and persist system message on ChatError" in {
      val (accountId, projectId) = setupProject()
      val nodeId = UUID.randomUUID()
      val taskId = UUID.randomUUID()

      val (agentId, conversationId) = setupAgentAndConversation(projectId, accountId, "error-agent", "ErrorBot")

      val (inQueue, outFuture) = openChannel()
      sendNodeReady(inQueue, nodeId, projectId)

      val sseEvents = subscribeSSE(projectId, agentId)
      activeConversations.add(conversationId)

      chatNodeManager.assignTask(projectId, agentId, "error-agent", taskId, createAssignment(taskId, conversationId))

      inQueue.offer(NodeChatEvent(
        taskId = taskId.toString,
        event = NodeChatEvent.Event.Error(ChatError("API key invalid", retryable = false))
      ))

      awaitCondition("error SSE published")(sseEvents.asScala.exists(_.eventType.contains("chat_error")))

      val errorEvent = sseEvents.asScala.find(_.eventType.contains("chat_error")).get
      errorEvent.data should include("API key invalid")

      // Verify error persisted as system message
      val messages = DB.readOnly { implicit session =>
        sql"SELECT sender_type, content FROM conversation_messages WHERE conversation_id = ${conversationId}::uuid"
          .map(rs => (rs.string("sender_type"), rs.string("content")))
          .list.apply()
      }
      messages should have length 1
      messages.head._1 shouldBe "system"
      messages.head._2 shouldBe "API key invalid"

      // Verify concurrency guard released (FR-011)
      activeConversations.contains(conversationId) shouldBe false

      inQueue.complete()
      Await.result(outFuture, 3.seconds)
    }

    "clean up orphaned tasks and publish errors on node disconnect" in {
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val agentId = UUID.randomUUID()
      val taskId = UUID.randomUUID()
      val conversationId = UUID.randomUUID()

      val (inQueue, outFuture) = openChannel()
      sendNodeReady(inQueue, nodeId, projectId)

      val sseEvents = subscribeSSE(projectId, agentId)
      activeConversations.add(conversationId)

      chatNodeManager.assignTask(projectId, agentId, "Agent", taskId, createAssignment(taskId, conversationId))
      chatNodeManager.getActiveTask(taskId) shouldBe defined

      // Disconnect by completing input stream
      inQueue.complete()
      Await.result(outFuture, 3.seconds)

      awaitCondition("orphan error SSE published")(sseEvents.asScala.exists(_.eventType.contains("chat_error")))

      val errorEvent = sseEvents.asScala.find(_.eventType.contains("chat_error")).get
      errorEvent.data should include("Node disconnected")

      // Verify full cleanup
      chatNodeManager.hasConnectedNodes(projectId) shouldBe false
      chatNodeManager.getActiveTask(taskId) shouldBe None
      activeConversations.contains(conversationId) shouldBe false
    }

    "accept NodeReady when cert identity matches claimed identity" in {
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val md = metadataWithPeerIdentity(nodeId, projectId)

      val (inQueue, inSource) = Source
        .queue[NodeChatEvent](64, OverflowStrategy.dropHead)
        .preMaterialize()
      val out = service.chatChannel(inSource, md)
      val outFuture = out.runWith(Sink.seq)

      inQueue.offer(NodeChatEvent(
        event = NodeChatEvent.Event.Ready(NodeReady(nodeId.toString, projectId.toString))
      ))
      awaitCondition("node registered")(chatNodeManager.hasConnectedNodes(projectId))
      chatNodeManager.hasConnectedNodes(projectId) shouldBe true

      inQueue.complete()
      Await.result(outFuture, 3.seconds)
    }

    "reject NodeReady when cert projectId does not match claimed projectId" in {
      val certProjectId = UUID.randomUUID()
      val claimedProjectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val md = metadataWithPeerIdentity(nodeId, certProjectId)

      val (inQueue, inSource) = Source
        .queue[NodeChatEvent](64, OverflowStrategy.dropHead)
        .preMaterialize()
      val out = service.chatChannel(inSource, md)
      val outFuture = out.runWith(Sink.seq)

      inQueue.offer(NodeChatEvent(
        event = NodeChatEvent.Event.Ready(NodeReady(nodeId.toString, claimedProjectId.toString))
      ))

      // Stream should close and node should NOT be registered
      Await.result(outFuture, 3.seconds)
      chatNodeManager.hasConnectedNodes(claimedProjectId) shouldBe false
      chatNodeManager.hasConnectedNodes(certProjectId) shouldBe false
    }

    "reject NodeReady when cert nodeId does not match claimed nodeId" in {
      val projectId = UUID.randomUUID()
      val certNodeId = UUID.randomUUID()
      val claimedNodeId = UUID.randomUUID()
      val md = metadataWithPeerIdentity(certNodeId, projectId)

      val (inQueue, inSource) = Source
        .queue[NodeChatEvent](64, OverflowStrategy.dropHead)
        .preMaterialize()
      val out = service.chatChannel(inSource, md)
      val outFuture = out.runWith(Sink.seq)

      inQueue.offer(NodeChatEvent(
        event = NodeChatEvent.Event.Ready(NodeReady(claimedNodeId.toString, projectId.toString))
      ))

      // Stream should close and node should NOT be registered
      Await.result(outFuture, 3.seconds)
      chatNodeManager.hasConnectedNodes(projectId) shouldBe false
    }

    "push task assignments through output stream" in {
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val agentId = UUID.randomUUID()
      val taskId = UUID.randomUUID()
      val conversationId = UUID.randomUUID()

      val (inQueue, outFuture) = openChannel()
      sendNodeReady(inQueue, nodeId, projectId)

      val assignment = createAssignment(taskId, conversationId)
      chatNodeManager.assignTask(projectId, agentId, "Agent", taskId, assignment)

      // Allow the assignment to flow through the queue
      Thread.sleep(200)

      inQueue.complete()
      val events = Await.result(outFuture, 3.seconds)

      events should have length 1
      events.head.event.isAssignment shouldBe true
      events.head.event.assignment.get.taskId shouldBe taskId.toString
    }
  }
