package com.orthanc.controlplane.actor

import com.orthanc.controlplane.config.StalenessConfig
import com.orthanc.controlplane.service.StalenessService
import com.typesafe.scalalogging.LazyLogging
import org.apache.pekko.actor.typed.{Behavior, SupervisorStrategy}
import org.apache.pekko.actor.typed.scaladsl.Behaviors

import scala.concurrent.duration.*

object StalenessSweepActor extends LazyLogging:

  sealed trait Command
  private case object Tick extends Command
  private case object TimerKey

  def apply(
      stalenessService: StalenessService,
      config: StalenessConfig
  ): Behavior[Command] =
    Behaviors.supervise(
      Behaviors.setup[Command] { context =>
        Behaviors.withTimers[Command] { timers =>
          timers.startTimerWithFixedDelay(TimerKey, Tick, config.sweepInterval)
          // Immediate first sweep on startup
          context.self ! Tick
          Behaviors.receiveMessage {
            case Tick =>
              try
                val staleCount = stalenessService.sweepStaleNodes(config.threshold)
                if staleCount > 0 then
                  logger.debug("Staleness sweep completed: {} node(s) marked STALE", staleCount)
                val decommissionedCount = stalenessService.sweepDrainingNodes(config.drainingDecommissionThreshold)
                if decommissionedCount > 0 then
                  logger.debug("Draining sweep completed: {} node(s) auto-decommissioned", decommissionedCount)
                val finalizedCount = stalenessService.sweepPendingDeletionProjects()
                if finalizedCount > 0 then
                  logger.info("Project deletion sweep completed: {} project(s) finalized", finalizedCount)
              catch
                case ex: Exception =>
                  logger.error("Staleness sweep failed", ex)
                  throw ex // Let supervisor handle restart
              Behaviors.same
          }
        }
      }
    ).onFailure(
      SupervisorStrategy.restartWithBackoff(1.second, 30.seconds, 0.2)
    )
