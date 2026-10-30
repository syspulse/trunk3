package io.haas.intercept.store

import scala.util.{Try,Success,Failure}

import com.typesafe.scalalogging.Logger

import akka.actor.typed.ActorRef
import akka.actor.typed.Behavior
import akka.actor.typed.scaladsl.Behaviors

import io.syspulse.skel.Command

import io.haas.intercept._
import io.haas.intercept.server._
import io.haas.intercept.Script

object InterceptRegistryProto {
  final case class GetScripts(replyTo: ActorRef[Try[Scripts]]) extends Command
  final case class GetScript(id:String,replyTo: ActorRef[Try[Scripts]]) extends Command

  final case class CreateScript(req: ScriptCreateReq, replyTo: ActorRef[Try[Scripts]]) extends Command
  final case class UpdateScript(req: ScriptUpdateReq, replyTo: ActorRef[Try[Scripts]]) extends Command
  final case class DeleteScript(id: String, replyTo: ActorRef[Try[String]]) extends Command
}

object InterceptRegistry {
  val log = Logger(s"${this}")

  implicit val ec: scala.concurrent.ExecutionContext = scala.concurrent.ExecutionContext.global

  import InterceptRegistryProto._

  // this var reference is unfortunately needed for Metrics access
  var store: ScriptStore = null

  def apply(store: ScriptStore = new ScriptStoreMem): Behavior[Command] = {
    this.store = store
    registry(store)
  }

  private def registry(store: ScriptStore): Behavior[Command] = {
    this.store = store

    Behaviors.receiveMessage {
      case GetScripts(replyTo) =>
        store.all.onComplete {
          case Success(oo) => replyTo ! Success(Scripts(oo, total=Some(oo.size)))
          case Failure(e) =>
            log.error("failed to get all", e)
            replyTo ! Failure(e)
        }
        Behaviors.same

      case GetScript(id, replyTo) =>
        store.??(Seq(id)).onComplete {
          case Success(oo) => replyTo ! Success(Scripts(oo, total=Some(oo.size)))
          case Failure(e) =>
            log.error(s"failed to get: ${id}", e)
            replyTo ! Failure(e)
        }
        Behaviors.same

      case CreateScript(req, replyTo) =>
        store.?(req.id).onComplete {
          case Success(_) =>
            replyTo ! Failure(new Exception(s"already exists: ${req.id}"))
          case Failure(_) =>
            val o = Script(req.id, src = req.src, ts0 = System.currentTimeMillis)
            store.+(o).onComplete {
              case Failure(e) => replyTo ! Failure(e)
              case Success(script) => replyTo ! Success(Scripts(Seq(script), total=Some(1)))
            }
        }
        Behaviors.same

      case UpdateScript(req, replyTo) =>
        // ATTENTION: Update is ++ !
        store.update(req.id, req.src).onComplete {
          case Success(o) =>
            replyTo ! Success(Scripts(Seq(o), total=Some(1)))
          case Failure(_) =>
            val o = Script(req.id, src = req.src, ts0 = System.currentTimeMillis)
            store.+(o).onComplete {
              case Failure(e) => replyTo ! Failure(e)
              case Success(script) => replyTo ! Success(Scripts(Seq(script), total=Some(1)))
            }
        }
        Behaviors.same

      case DeleteScript(id, replyTo) =>
        store.del(id).onComplete {
          case Success(_) => replyTo ! Success(id)
          case Failure(e) => replyTo ! Failure(e)
        }
        Behaviors.same
    }
  }
}
