package com.orthanc.controlplane.service

import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.http.scaladsl.model.sse.ServerSentEvent
import org.apache.pekko.stream.{Materializer, OverflowStrategy}
import org.apache.pekko.stream.scaladsl.{Source, SourceQueueWithComplete}
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import scala.jdk.CollectionConverters.*

class ChatStreamManager extends LazyLogging:

  private case class QueueEntry(id: String, queue: SourceQueueWithComplete[ServerSentEvent])

  // Key: (projectId, agentId) -> Set of registered queues
  private val subscribers = new ConcurrentHashMap[(UUID, UUID), java.util.concurrent.CopyOnWriteArrayList[QueueEntry]]()

  def subscribe(projectId: UUID, agentId: UUID)(implicit mat: Materializer): (Source[ServerSentEvent, ?], String) =
    val queueId = UUID.randomUUID().toString
    val (queue, source) = Source.queue[ServerSentEvent](256, OverflowStrategy.dropHead).preMaterialize()

    val key = (projectId, agentId)
    subscribers.computeIfAbsent(key, _ => new java.util.concurrent.CopyOnWriteArrayList[QueueEntry]())
    subscribers.get(key).add(QueueEntry(queueId, queue))

    logger.debug(s"SSE subscriber $queueId registered for project=$projectId agent=$agentId")
    (source, queueId)

  def publish(projectId: UUID, agentId: UUID, event: ServerSentEvent): Unit =
    val key = (projectId, agentId)
    val entries = subscribers.get(key)
    if entries != null then
      entries.asScala.foreach { entry =>
        entry.queue.offer(event)
      }

  def unsubscribe(projectId: UUID, agentId: UUID, queueId: String): Unit =
    val key = (projectId, agentId)
    val entries = subscribers.get(key)
    if entries != null then
      entries.asScala.find(_.id == queueId).foreach { entry =>
        entry.queue.complete()
        entries.removeIf(_.id == queueId)
        logger.debug(s"SSE subscriber $queueId unregistered for project=$projectId agent=$agentId")
      }
      if entries.isEmpty then subscribers.remove(key)
