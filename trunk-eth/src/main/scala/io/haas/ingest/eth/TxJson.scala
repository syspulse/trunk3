package io.haas.ingest.eth

import scala.jdk.CollectionConverters._

import scala.util.Random

import spray.json._
import DefaultJsonProtocol._

import io.haas.ingest.eth.BlockJson
import io.haas.ingest.eth.LogJson

object TxJson extends DefaultJsonProtocol {
  import BlockJson._
  import LogJson._

  // Tx has 23 fields; spray-json ProductFormats stop at 22
  implicit object jf_tx extends RootJsonFormat[Tx] {
    def write(t: Tx): JsValue = JsObject(
      "i" -> t.i.toJson,
      "hash" -> t.hash.toJson,
      "from" -> t.from.toJson,
      "to" -> t.to.toJson,
      "gas" -> t.gas.toJson,
      "p" -> t.p.toJson,
      "inp" -> t.inp.toJson,
      "v" -> t.v.toJson,
      "non" -> t.non.toJson,
      "fee" -> t.fee.toJson,
      "tip" -> t.tip.toJson,
      "typ" -> t.typ.toJson,
      "used2" -> t.used2.toJson,
      "used" -> t.used.toJson,
      "con" -> t.con.toJson,
      "root" -> t.root.toJson,
      "st" -> t.st.toJson,
      "p0" -> t.p0.toJson,
      "block" -> t.block.toJson,
      "logs" -> t.logs.toJson,
      "auth" -> t.auth.toJson,
      "accs" -> t.accs.toJson,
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
        req[Int]("i"),
        req[String]("hash"),
        req[String]("from"),
        req[Option[String]]("to"),
        req[Long]("gas"),
        req[Option[BigInt]]("p"),
        req[String]("inp"),
        req[BigInt]("v"),
        req[BigInt]("non"),
        req[Option[BigInt]]("fee"),
        req[Option[BigInt]]("tip"),
        req[Option[Int]]("typ"),
        req[Long]("used2"),
        req[Long]("used"),
        req[Option[String]]("con"),
        req[Option[String]]("root"),
        req[Option[Int]]("st"),
        req[Option[BigInt]]("p0"),
        req[Block]("block"),
        req[Array[LogTx]]("logs"),
        opt[Array[AuthTx]]("auth"),
        opt[Array[AccTx]]("accs"),
        opt[String]("sim"),
      )
    }
  }
}
