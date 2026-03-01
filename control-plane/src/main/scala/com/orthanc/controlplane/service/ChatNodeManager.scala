package com.orthanc.controlplane.service

import com.typesafe.scalalogging.LazyLogging
import com.orthanc.uruk.v1.{ChatTaskAssignment, ControlPlaneChatEvent}

import java.time.Instant
import java.util.UUID
import java.util.concurrent.{ConcurrentHashMap, Executors, ScheduledFuture, TimeUnit}
import scala.jdk.CollectionConverters.*

/** Tracks connected chat channel nodes and routes chat task assignments.
  *
  * Each node agent opens a bidirectional gRPC stream (ChatChannel). When the
  * node sends NodeReady, it is registered here. Task assignments are pushed
  * through the node's stream via a callback queue.
  *
  * Includes a 60-second no-token timeout (FR-015): if no ChatToken is received
  * within 60 seconds of task assignment, the task is treated as failed.
  */
class ChatNodeManager extends LazyLogging:

  /** Represents a connected node with its task-push callback. */
  case class ConnectedNode(
      nodeId: UUID,
      projectId: UUID,
      pushEvent: ControlPlaneChatEvent => Unit
  )

  /** Represents an in-flight chat task routed to a specific node. */
  case class ActiveTask(
      taskId: UUID,
      conversationId: UUID,
      nodeId: UUID,
      projectId: UUID,
      agentId: UUID,
      agentName: String,
      assignedAt: Instant,
      @volatile var lastActivityAt: Instant,
      @volatile var firstTokenLogged: Boolean = false
  )

  // projectId -> list of connected nodes for that project
  private val connectedNodes =
    new ConcurrentHashMap[UUID, java.util.concurrent.CopyOnWriteArrayList[ConnectedNode]]()

  // taskId -> active task tracking
  private val activeTasks = new ConcurrentHashMap[UUID, ActiveTask]()

  // Timeout callback — set by ChatExecutionServiceImpl to handle timed-out tasks
  @volatile private var timeoutCallback: Option[ActiveTask => Unit] = None

  // Scheduler for timeout sweep (runs every 10 seconds)
  private val scheduler = Executors.newSingleThreadScheduledExecutor(r => {
    val t = new Thread(r, "chat-task-timeout-sweep")
    t.setDaemon(true)
    t
  })
  private val timeoutSeconds = 60L
  private var sweepHandle: Option[ScheduledFuture[?]] = None

  /** Set the callback invoked when a task times out (called from ChatExecutionServiceImpl). */
  def onTaskTimeout(callback: ActiveTask => Unit): Unit =
    timeoutCallback = Some(callback)

  /** Start the periodic timeout sweep. */
  def startTimeoutSweep(): Unit =
    sweepHandle = Some(scheduler.scheduleAtFixedRate(
      () => sweepTimedOutTasks(),
      timeoutSeconds,
      10, // check every 10 seconds
      TimeUnit.SECONDS
    ))

  /** Stop the timeout sweep (for graceful shutdown). */
  def stopTimeoutSweep(): Unit =
    sweepHandle.foreach(_.cancel(false))
    scheduler.shutdown()

  private def sweepTimedOutTasks(): Unit =
    val now = Instant.now()
    val cutoff = now.minusSeconds(timeoutSeconds)
    activeTasks.values().asScala.foreach { task =>
      if task.lastActivityAt.isBefore(cutoff) then
        logger.warn(s"Chat task timed out (no activity for ${timeoutSeconds}s): task=${task.taskId} node=${task.nodeId}")
        activeTasks.remove(task.taskId)
        timeoutCallback.foreach(cb => cb(task))
    }

  /** Register a node as available for chat task assignment. */
  def registerNode(nodeId: UUID, projectId: UUID, pushEvent: ControlPlaneChatEvent => Unit): Unit =
    val node = ConnectedNode(nodeId, projectId, pushEvent)
    connectedNodes.computeIfAbsent(projectId, _ => new java.util.concurrent.CopyOnWriteArrayList[ConnectedNode]())
    connectedNodes.get(projectId).add(node)
    logger.info(s"Chat node registered: node=$nodeId project=$projectId")

  /** Unregister a node (e.g., on stream close or disconnect). */
  def unregisterNode(nodeId: UUID, projectId: UUID): Unit =
    val nodes = connectedNodes.get(projectId)
    if nodes != null then
      nodes.removeIf(_.nodeId == nodeId)
      if nodes.isEmpty then connectedNodes.remove(projectId)
    logger.info(s"Chat node unregistered: node=$nodeId project=$projectId")

  /** Assign a chat task to a connected node for the given project.
    *
    * @return Right(nodeId) if task was pushed to a node, Left(error) otherwise.
    */
  def assignTask(
      projectId: UUID,
      agentId: UUID,
      agentName: String,
      taskId: UUID,
      assignment: ChatTaskAssignment
  ): Either[String, UUID] =
    val nodes = connectedNodes.get(projectId)
    if nodes == null || nodes.isEmpty then
      return Left("No chat-capable nodes are connected for this project")

    // Pick the first available node (round-robin can be added later)
    val node = nodes.asScala.head
    val now = Instant.now()

    // Track active task
    activeTasks.put(
      taskId,
      ActiveTask(
        taskId = taskId,
        conversationId = UUID.fromString(assignment.conversationId),
        nodeId = node.nodeId,
        projectId = projectId,
        agentId = agentId,
        agentName = agentName,
        assignedAt = now,
        lastActivityAt = now
      )
    )

    // Push assignment through the node's bidirectional stream
    val event = ControlPlaneChatEvent(
      event = ControlPlaneChatEvent.Event.Assignment(assignment)
    )
    node.pushEvent(event)

    logger.debug(s"Chat task assigned: task=$taskId node=${node.nodeId} project=$projectId")
    Right(node.nodeId)

  /** Record activity for a task (e.g., when a token is received). */
  def touchTask(taskId: UUID): Unit =
    val task = activeTasks.get(taskId)
    if task != null then
      task.lastActivityAt = Instant.now()

  /** Get an active task by its ID (for callback routing). */
  def getActiveTask(taskId: UUID): Option[ActiveTask] =
    Option(activeTasks.get(taskId))

  /** Remove an active task (on completion or error). */
  def removeActiveTask(taskId: UUID): Option[ActiveTask] =
    Option(activeTasks.remove(taskId))

  /** Get active task IDs for a specific node (for disconnect cleanup). */
  def getActiveTasksForNode(nodeId: UUID): List[ActiveTask] =
    activeTasks.values().asScala.filter(_.nodeId == nodeId).toList

  /** Check if any chat-capable node is connected for a project. */
  def hasConnectedNodes(projectId: UUID): Boolean =
    val nodes = connectedNodes.get(projectId)
    nodes != null && !nodes.isEmpty
