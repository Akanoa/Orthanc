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

  // Key: (projectId, roleId) -> Set of registered queues
  private val subscribers = new ConcurrentHashMap[(UUID, UUID), java.util.concurrent.CopyOnWriteArrayList[QueueEntry]]()

  def subscribe(projectId: UUID, roleId: UUID)(implicit mat: Materializer): (Source[ServerSentEvent, ?], String) =
    val queueId = UUID.randomUUID().toString
    val (queue, source) = Source.queue[ServerSentEvent](256, OverflowStrategy.dropHead).preMaterialize()

    val key = (projectId, roleId)
    subscribers.computeIfAbsent(key, _ => new java.util.concurrent.CopyOnWriteArrayList[QueueEntry]())
    subscribers.get(key).add(QueueEntry(queueId, queue))

    logger.debug(s"SSE subscriber $queueId registered for project=$projectId role=$roleId")
    (source, queueId)

  def publish(projectId: UUID, roleId: UUID, event: ServerSentEvent): Unit =
    val key = (projectId, roleId)
    val entries = subscribers.get(key)
    if entries != null then
      entries.asScala.foreach { entry =>
        entry.queue.offer(event)
      }

  def unsubscribe(projectId: UUID, roleId: UUID, queueId: String): Unit =
    val key = (projectId, roleId)
    val entries = subscribers.get(key)
    if entries != null then
      entries.asScala.find(_.id == queueId).foreach { entry =>
        entry.queue.complete()
        entries.removeIf(_.id == queueId)
        logger.debug(s"SSE subscriber $queueId unregistered for project=$projectId role=$roleId")
      }
      if entries.isEmpty then subscribers.remove(key)
