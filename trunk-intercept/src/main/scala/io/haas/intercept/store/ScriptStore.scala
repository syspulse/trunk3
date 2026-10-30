package io.haas.intercept.store

import scala.concurrent.Future

import io.syspulse.skel.store.Store
import io.haas.intercept.Script

trait ScriptStore extends Store[Script,String] {

  def getKey(e: Script): String = e.id
  def +(s:Script):Future[Script]
  def del(id:String):Future[String]
  def ?(id:String):Future[Script]
  def all:Future[Seq[Script]]
  def size:Future[Long]
  def update(id:String, src:String):Future[Script]
  def clear():Future[ScriptStore]

  protected def modify(o:Script,src:String):Script = {
    o.copy(ts = System.currentTimeMillis, src = src, ts0 = o.ts0)
  }

}
