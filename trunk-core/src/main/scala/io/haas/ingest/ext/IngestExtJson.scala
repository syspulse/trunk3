package io.haas.ingest.ext

import scala.jdk.CollectionConverters._

import scala.util.Random

import spray.json._
import DefaultJsonProtocol._

import io.syspulse.skel.service.JsonCommon

object IngestExtJson extends DefaultJsonProtocol with NullOptions { //JsonCommon {
  import DefaultJsonProtocol._ 

  implicit val jf_etl_logtx:RootJsonFormat[Log] = jsonFormat4(Log)
  implicit val jf_etl_acc:RootJsonFormat[Acc] = jsonFormat2(Acc)
  implicit val jf_etl_auth:RootJsonFormat[Auth] = jsonFormat6(Auth)

  // Tx has 23 fields; spray-json ProductFormats stop at 22
  // lazy: Block <-> Tx circular reference
  implicit lazy val jf_etl_tx: JsonFormat[Tx] = lazyFormat(new RootJsonFormat[Tx] {
    def write(t: Tx): JsValue = JsObject(
      "hash" -> t.hash.toJson,
      "nonce" -> t.nonce.toJson,
      "transaction_index" -> t.transaction_index.toJson,
      "from_address" -> t.from_address.toJson,
      "to_address" -> t.to_address.toJson,
      "value" -> t.value.toJson,
      "gas" -> t.gas.toJson,
      "gas_price" -> t.gas_price.toJson,
      "input" -> t.input.toJson,
      "max_fee_per_gas" -> t.max_fee_per_gas.toJson,
      "max_priority_fee_per_gas" -> t.max_priority_fee_per_gas.toJson,
      "transaction_type" -> t.transaction_type.toJson,
      "receipt_cumulative_gas_used" -> t.receipt_cumulative_gas_used.toJson,
      "receipt_gas_used" -> t.receipt_gas_used.toJson,
      "receipt_contract_address" -> t.receipt_contract_address.toJson,
      "receipt_root" -> t.receipt_root.toJson,
      "receipt_status" -> t.receipt_status.toJson,
      "receipt_effective_gas_price" -> t.receipt_effective_gas_price.toJson,
      "block" -> t.block.toJson,
      "logs" -> t.logs.toJson,
      "authorizationList" -> t.authorizationList.toJson,
      "accessList" -> t.accessList.toJson,
      "sim" -> t.sim.toJson,
    )

    def read(value: JsValue): Tx = {
      val f = value.asJsObject.fields
      def req[A:JsonReader](k: String): A = f(k).convertTo[A]
      def opt[A:JsonReader](k: String): Option[A] =
        f.get(k) match {
          case None | Some(JsNull) => None
          case Some(v) => Some(v.convertTo[A])
        }

      Tx(
        req[String]("hash"),
        req[BigInt]("nonce"),
        req[Int]("transaction_index"),
        req[String]("from_address"),
        req[Option[String]]("to_address"),
        req[BigInt]("value"),
        req[Long]("gas"),
        req[Option[BigInt]]("gas_price"),
        req[String]("input"),
        req[Option[BigInt]]("max_fee_per_gas"),
        req[Option[BigInt]]("max_priority_fee_per_gas"),
        req[Option[Int]]("transaction_type"),
        req[Long]("receipt_cumulative_gas_used"),
        req[Long]("receipt_gas_used"),
        req[Option[String]]("receipt_contract_address"),
        req[Option[String]]("receipt_root"),
        req[Option[Int]]("receipt_status"),
        req[Option[BigInt]]("receipt_effective_gas_price"),
        req[Block]("block"),
        req[Array[Log]]("logs"),
        opt[Array[Auth]]("authorizationList"),
        opt[Array[Acc]]("accessList"),
        opt[String]("sim"),
      )
    }
  })

  implicit lazy val jf_ext_block: JsonFormat[Block] = lazyFormat(jsonFormat20(Block))
}
