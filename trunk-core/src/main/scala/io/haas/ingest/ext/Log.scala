package io.haas.ingest.ext

import io.syspulse.skel.Ingestable
import io.syspulse.skel.util.Util

case class Log(
  index:Int,
  address:String,
  data:String,  
  topics:Array[String] = Array(), 
) extends Ingestable {
  
  override def toString = Util.toStringWithArray(this)
}

// EIP-2930 accessList entry
case class Acc(
  address:String,
  storage_keys:Array[String] = Array(),
) extends Ingestable {
  override def toString = Util.toStringWithArray(this)
}

// EIP-7702 authorizationList entry
case class Auth(
  address:String,
  chain_id:BigInt,
  nonce:BigInt,
  r:String,
  s:String,
  y_parity:Int,
) extends Ingestable {
  override def toString = Util.toStringWithArray(this)
}
