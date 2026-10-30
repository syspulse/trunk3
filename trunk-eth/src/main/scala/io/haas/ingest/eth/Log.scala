package io.haas.ingest.eth

import io.syspulse.skel.Ingestable
import io.syspulse.skel.util.Util

case class Log(
  ts:Long,
  blk:Long,
  con:String,
  data:String,
  hash:String,   // transaction hash !
  topics:Array[String] = Array(), 
  i:Int,         // log index
  tix:Int        // transaction index in block
  
) extends Ingestable {
  override def getKey:Option[Any] = Some(hash)
    
  override def toString = Util.toStringWithArray(this)
}

// used only in Fat Tx
case class LogTx(
  i:Int,         // log index
  contract:String,
  data:String,  
  topics:Array[String] = Array(), 
) extends Ingestable {
  
  override def toString = Util.toStringWithArray(this)
}

// EIP-2930 accessList entry (Fat Tx)
case class AccTx(
  addr:String,
  keys:Array[String] = Array(),
) extends Ingestable {
  override def toString = Util.toStringWithArray(this)
}

// EIP-7702 authorizationList entry (Fat Tx)
case class AuthTx(
  addr:String,
  cid:BigInt,   // chainId
  non:BigInt,   // nonce
  r:String,
  s:String,
  yp:Int,       // yParity
) extends Ingestable {
  override def toString = Util.toStringWithArray(this)
}
