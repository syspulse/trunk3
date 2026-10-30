package io.haas.ingest.eth.flow.rpc3

import scala.jdk.CollectionConverters._
import scala.concurrent.duration.{Duration,FiniteDuration}
import com.typesafe.scalalogging.Logger

import akka.util.ByteString
import akka.http.javadsl.Http
import akka.http.scaladsl.model.HttpRequest
import akka.http.scaladsl.model.headers.Accept
import akka.http.scaladsl.model.MediaTypes
import akka.http.scaladsl
import akka.stream.scaladsl.Source
import akka.stream.scaladsl.Flow

import io.syspulse.skel
import io.syspulse.skel.config._
import io.syspulse.skel.util.Util
import io.syspulse.skel.config._

import io.syspulse.skel.ingest._
import io.syspulse.skel.ingest.store._
import io.syspulse.skel.ingest.flow.Pipeline

import spray.json._
import DefaultJsonProtocol._
import io.syspulse.skel.serde.Parq._
import com.github.mjakubowski84.parquet4s.{ParquetRecordEncoder,ParquetSchemaResolver}

import java.util.concurrent.TimeUnit

import io.haas.ingest.eth.flow.etl.{Tx,Block,Log}
import io.haas.ingest.eth.flow.etl.EtlJson._

import io.haas.ingest.Config

import io.haas.ingest.eth.flow.rpc3._
import io.syspulse.skel.blockchain.eth.EthUtil

class PipelineBlockETL(config:Config) extends PipelineRpcExtETL[Block](config) {

  def apiSuffix():String = s"/block.etl"

  def transform(blk: RpcBlock): Seq[Block] = {
    val block = decodeBlock(blk, commit = false)
    // commit cursor
    cursor.commit(block.number)

    Seq(block)
  }
}
