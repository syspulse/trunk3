package io.haas.intercept.store

import scala.concurrent.{Future, ExecutionContext}
import com.typesafe.scalalogging.Logger

import io.haas.intercept.Script

class ScriptStoreMem extends ScriptStore {
  val log = Logger(s"${this}")

  implicit private val ec: ExecutionContext = scala.concurrent.ExecutionContext.global

  var scripts: Map[String,Script] = Map()

  def all: Future[Seq[Script]] = Future.successful(scripts.values.toSeq)

  def size: Future[Long] = Future.successful(scripts.size.toLong)

  def +(o:Script): Future[Script] = {
    scripts = scripts + (o.id -> o)
    log.debug(s"add: ${o}")
    Future.successful(o)
  }

  def del(id:String): Future[String] = {
    val sz = scripts.size
    scripts = scripts - id
    log.info(s"del: ${id}")
    if(sz == scripts.size) Future.failed(new Exception(s"not found: ${id}"))
    else Future.successful(id)
  }

  def ?(id:String): Future[Script] = scripts.get(id) match {
    case Some(u) => Future.successful(u)
    case None => Future.failed(new Exception(s"not found: ${id}"))
  }

  def clear(): Future[ScriptStore] = {
    scripts = Map()
    Future.successful(this)
  }

  def update(id:String, src:String): Future[Script] = {
    ?(id).flatMap { o =>
      this.+(modify(o, src))
    }
  }
}
