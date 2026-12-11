package io.haas.ingest.ext

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import spray.json._
import IngestExtJson._

class IngestExtJsonSpec extends AnyWordSpec with Matchers {

  val block = """{
    "number":21000000,"hash":"0xb1","parent_hash":"0xb0",
    "logs_bloom":"0x00","transactions_root":"0xt","state_root":"0xs","receipts_root":"0xr",
    "miner":"0xminer","difficulty":0,"size":1000,"extra_data":"0x",
    "gas_limit":30000000,"gas_used":15000000,"timestamp":1700000000000,"transaction_count":1
  }"""

  // Producers older than 0.21.0 (spray-json without NullOptions) omit every None field
  val txOmitted = s"""{
    "hash":"0xh1","nonce":7,"transaction_index":0,
    "from_address":"0xfrom","value":0,"gas":21000,"input":"0x",
    "receipt_cumulative_gas_used":21000,"receipt_gas_used":21000,
    "block":${block},
    "logs":[]
  }"""

  // 0.21.0 writes every None field as null
  val txNulls = s"""{
    "hash":"0xh1","nonce":7,"transaction_index":0,
    "from_address":"0xfrom","to_address":null,"value":0,"gas":21000,"gas_price":null,"input":"0x",
    "max_fee_per_gas":null,"max_priority_fee_per_gas":null,"transaction_type":null,
    "receipt_cumulative_gas_used":21000,"receipt_gas_used":21000,
    "receipt_contract_address":null,"receipt_root":null,"receipt_status":null,"receipt_effective_gas_price":null,
    "block":${block},
    "logs":[],"authorizationList":null,"accessList":null,"sim":null
  }"""

  def assertAllOptionalEmpty(tx: Tx) = {
    tx.hash should === ("0xh1")
    tx.block.number should === (21000000L)
    tx.to_address should === (None)
    tx.gas_price should === (None)
    tx.max_fee_per_gas should === (None)
    tx.max_priority_fee_per_gas should === (None)
    tx.transaction_type should === (None)
    tx.receipt_contract_address should === (None)
    tx.receipt_root should === (None)
    tx.receipt_status should === (None)
    tx.receipt_effective_gas_price should === (None)
    tx.authorizationList should === (None)
    tx.accessList should === (None)
    tx.sim should === (None)
  }

  "IngestExtJson Tx" should {
    "read a Tx with every optional field omitted (pre-0.21.0 producers)" in {
      assertAllOptionalEmpty(txOmitted.parseJson.convertTo[Tx])
    }

    "read a Tx with every optional field set to null (0.21.0 producers)" in {
      assertAllOptionalEmpty(txNulls.parseJson.convertTo[Tx])
    }

    "round-trip a Tx with every optional field set" in {
      val tx0 = txOmitted.parseJson.convertTo[Tx]
      val tx1 = tx0.copy(
        to_address = Some("0xto"),
        gas_price = Some(BigInt(10)),
        max_fee_per_gas = Some(BigInt(20)),
        max_priority_fee_per_gas = Some(BigInt(2)),
        transaction_type = Some(2),
        receipt_contract_address = Some("0xcontract"),
        receipt_root = Some("0xroot"),
        receipt_status = Some(1),
        receipt_effective_gas_price = Some(BigInt(12)),
        accessList = Some(Array(Acc("0xacc", Array("0x01")))),
        sim = Some("sim")
      )
      val tx2 = tx1.toJson.compactPrint.parseJson.convertTo[Tx]
      tx2.to_address should === (Some("0xto"))
      tx2.gas_price should === (Some(BigInt(10)))
      tx2.max_fee_per_gas should === (Some(BigInt(20)))
      tx2.max_priority_fee_per_gas should === (Some(BigInt(2)))
      tx2.transaction_type should === (Some(2))
      tx2.receipt_contract_address should === (Some("0xcontract"))
      tx2.receipt_root should === (Some("0xroot"))
      tx2.receipt_status should === (Some(1))
      tx2.receipt_effective_gas_price should === (Some(BigInt(12)))
      tx2.accessList.map(_.head.address) should === (Some("0xacc"))
      tx2.sim should === (Some("sim"))
    }

    "still reject a Tx without a required field" in {
      val noHash = JsObject(txOmitted.parseJson.asJsObject.fields - "hash")
      an [Exception] should be thrownBy noHash.convertTo[Tx]
    }
  }
}
