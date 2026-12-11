package io.haas.ingest.eth

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import spray.json._
import TxJson._

class TxJsonSpec extends AnyWordSpec with Matchers {

  val block = """{
    "i":21000000,"hash":"0xb1","phash":"0xb0","bloom":"0x00","txrt":"0xt","strt":"0xs","rert":"0xr",
    "miner":"0xminer","dif":0,"sz":1000,"data":"0x","used":15000000,"gas":30000000,
    "ts":1700000000000,"txn":1
  }"""

  val txOmitted = s"""{
    "i":0,"hash":"0xh1","from":"0xfrom","gas":21000,"inp":"0x","v":0,"non":7,
    "used2":21000,"used":21000,"block":${block},"logs":[]
  }"""

  "TxJson" should {
    "read a Tx with every optional field omitted" in {
      val tx = txOmitted.parseJson.convertTo[Tx]
      tx.hash should === ("0xh1")
      tx.to should === (None)
      tx.p should === (None)
      tx.fee should === (None)
      tx.tip should === (None)
      tx.typ should === (None)
      tx.con should === (None)
      tx.root should === (None)
      tx.st should === (None)
      tx.p0 should === (None)
    }

    "round-trip a Tx with optional fields set" in {
      val tx0 = txOmitted.parseJson.convertTo[Tx]
      val tx1 = tx0.copy(to = Some("0xto"), fee = Some(BigInt(20)), con = Some("0xcontract"), st = Some(1))
      val tx2 = tx1.toJson.compactPrint.parseJson.convertTo[Tx]
      tx2.to should === (Some("0xto"))
      tx2.fee should === (Some(BigInt(20)))
      tx2.con should === (Some("0xcontract"))
      tx2.st should === (Some(1))
      tx2.root should === (None)
    }
  }
}
