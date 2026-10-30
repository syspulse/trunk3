package io.haas.ingest.eth.flow.etl

import scala.jdk.CollectionConverters._

import scala.util.Random

import spray.json._
import DefaultJsonProtocol._

import io.haas.ingest.eth.BlockJson
import io.haas.ingest.eth.LogJson
import io.syspulse.skel.service.JsonCommon

import io.haas.ingest.ext.IngestExtJson
import io.haas.ingest.ext.{Block, Log, Tx, Acc, Auth}

object EtlJson extends DefaultJsonProtocol { //JsonCommon {
  implicit lazy val jf_etl_block: JsonFormat[Block] = IngestExtJson.jf_ext_block
  implicit lazy val jf_etl_logtx: RootJsonFormat[Log] = IngestExtJson.jf_etl_logtx
  implicit lazy val jf_etl_acc: RootJsonFormat[Acc] = IngestExtJson.jf_etl_acc
  implicit lazy val jf_etl_auth: RootJsonFormat[Auth] = IngestExtJson.jf_etl_auth
  implicit lazy val jf_etl_tx: JsonFormat[Tx] = IngestExtJson.jf_etl_tx
}
