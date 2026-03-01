package com.orthanc.controlplane.service

import com.orthanc.uruk.v1.{ChatTaskAssignment, ConversationMessage, ControlPlaneChatEvent}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.UUID
import scala.collection.mutable.ListBuffer

class ChatNodeManagerSpec extends AnyWordSpec with Matchers:

  private def createManager() = ChatNodeManager()

  private def createPushSink(): (ControlPlaneChatEvent => Unit, ListBuffer[ControlPlaneChatEvent]) =
    val events = ListBuffer.empty[ControlPlaneChatEvent]
    val push: ControlPlaneChatEvent => Unit = e => events += e
    (push, events)

  private def createAssignment(
      taskId: UUID = UUID.randomUUID(),
      conversationId: UUID = UUID.randomUUID()
  ): ChatTaskAssignment =
    ChatTaskAssignment(
      taskId = taskId.toString,
      conversationId = conversationId.toString,
      providerType = "ollama",
      endpointUrl = "http://localhost:11434",
      apiKey = "",
      model = "llama2",
      systemPrompt = "You are a test.",
      messages = Seq(ConversationMessage(role = "user", content = "hello"))
    )

  "ChatNodeManager" should {

    "register and unregister nodes" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val (push, _) = createPushSink()

      manager.hasConnectedNodes(projectId) shouldBe false

      manager.registerNode(nodeId, projectId, push)
      manager.hasConnectedNodes(projectId) shouldBe true

      manager.unregisterNode(nodeId, projectId)
      manager.hasConnectedNodes(projectId) shouldBe false
    }

    "assign task to a connected node" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val roleId = UUID.randomUUID()
      val taskId = UUID.randomUUID()
      val (push, events) = createPushSink()

      manager.registerNode(nodeId, projectId, push)

      val assignment = createAssignment(taskId)
      val result = manager.assignTask(projectId, roleId, "Analyst", taskId, assignment)

      result shouldBe Right(nodeId)
      events should have length 1
      events.head.event.isAssignment shouldBe true
      events.head.event.assignment.get.taskId shouldBe taskId.toString
    }

    "return error when no nodes are connected" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val taskId = UUID.randomUUID()
      val roleId = UUID.randomUUID()

      val result = manager.assignTask(projectId, roleId, "Agent", taskId, createAssignment(taskId))

      result.isLeft shouldBe true
      result.left.toOption.get should include("No chat-capable nodes")
    }

    "track active tasks" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val roleId = UUID.randomUUID()
      val taskId = UUID.randomUUID()
      val (push, _) = createPushSink()

      manager.registerNode(nodeId, projectId, push)
      manager.assignTask(projectId, roleId, "Agent", taskId, createAssignment(taskId))

      val active = manager.getActiveTask(taskId)
      active shouldBe defined
      active.get.taskId shouldBe taskId
      active.get.nodeId shouldBe nodeId
      active.get.agentId shouldBe roleId
    }

    "remove active task on completion" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val taskId = UUID.randomUUID()
      val (push, _) = createPushSink()

      manager.registerNode(nodeId, projectId, push)
      manager.assignTask(projectId, UUID.randomUUID(), "Agent", taskId, createAssignment(taskId))

      val removed = manager.removeActiveTask(taskId)
      removed shouldBe defined
      removed.get.taskId shouldBe taskId

      manager.getActiveTask(taskId) shouldBe None
    }

    "get active tasks for a specific node" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val (push, _) = createPushSink()

      manager.registerNode(nodeId, projectId, push)

      val taskId1 = UUID.randomUUID()
      val taskId2 = UUID.randomUUID()
      manager.assignTask(projectId, UUID.randomUUID(), "Agent", taskId1, createAssignment(taskId1))
      manager.assignTask(projectId, UUID.randomUUID(), "Agent", taskId2, createAssignment(taskId2))

      val tasks = manager.getActiveTasksForNode(nodeId)
      tasks should have length 2
      tasks.map(_.taskId).toSet shouldBe Set(taskId1, taskId2)
    }

    "select connected node for the correct project" in {
      val manager = createManager()
      val projectA = UUID.randomUUID()
      val projectB = UUID.randomUUID()
      val nodeA = UUID.randomUUID()
      val nodeB = UUID.randomUUID()
      val (pushA, eventsA) = createPushSink()
      val (pushB, eventsB) = createPushSink()

      manager.registerNode(nodeA, projectA, pushA)
      manager.registerNode(nodeB, projectB, pushB)

      val taskId = UUID.randomUUID()
      val result = manager.assignTask(projectA, UUID.randomUUID(), "Agent", taskId, createAssignment(taskId))

      result shouldBe Right(nodeA)
      eventsA should have length 1
      eventsB shouldBe empty
    }

    "handle multiple nodes for same project" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val node1 = UUID.randomUUID()
      val node2 = UUID.randomUUID()
      val (push1, _) = createPushSink()
      val (push2, _) = createPushSink()

      manager.registerNode(node1, projectId, push1)
      manager.registerNode(node2, projectId, push2)

      manager.hasConnectedNodes(projectId) shouldBe true

      // Unregister first node — project still has nodes
      manager.unregisterNode(node1, projectId)
      manager.hasConnectedNodes(projectId) shouldBe true

      // Unregister second node — no more nodes
      manager.unregisterNode(node2, projectId)
      manager.hasConnectedNodes(projectId) shouldBe false
    }

    "handle disconnect cleanup: orphaned tasks for node" in {
      val manager = createManager()
      val projectId = UUID.randomUUID()
      val nodeId = UUID.randomUUID()
      val (push, _) = createPushSink()

      manager.registerNode(nodeId, projectId, push)

      val taskId1 = UUID.randomUUID()
      val taskId2 = UUID.randomUUID()
      manager.assignTask(projectId, UUID.randomUUID(), "Agent", taskId1, createAssignment(taskId1))
      manager.assignTask(projectId, UUID.randomUUID(), "Agent", taskId2, createAssignment(taskId2))

      // Simulate disconnect: get orphaned tasks then clean up
      val orphaned = manager.getActiveTasksForNode(nodeId)
      orphaned should have length 2

      orphaned.foreach(t => manager.removeActiveTask(t.taskId))
      manager.unregisterNode(nodeId, projectId)

      manager.getActiveTasksForNode(nodeId) shouldBe empty
      manager.hasConnectedNodes(projectId) shouldBe false
    }
  }
