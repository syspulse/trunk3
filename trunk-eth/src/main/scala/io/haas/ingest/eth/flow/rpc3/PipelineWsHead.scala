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

import io.haas.ingest.Config

import io.haas.ingest.eth
import io.syspulse.skel.blockchain.eth.EthUtil

import io.haas.core.RetryException

import io.haas.ingest.PipelineIngest

abstract class PipelineWsHead[E <: skel.Ingestable,T <: skel.Ingestable](config:Config)
  (implicit val fmtE:JsonFormat[E],parqEncoders:ParquetRecordEncoder[E],parsResolver:ParquetSchemaResolver[E]) extends 
  PipelineFlowWS[RpcSubscriptionHeadResult,E,E](config) {
  
  def apiSuffix():String = s"/stream.block"

  //def decodeTransactions(block: RpcBlock)(implicit config:Config,uri:String): (Seq[T],Seq[RpcReceipt])

  def decodeBlock(blockNumber:Long):Seq[T] = {
    val blockHex = s"0x${blockNumber.toHexString}"
    val req = 
      s"""{
            "jsonrpc":"2.0","method":"eth_getBlockByNumber",
            "params":["${blockHex}",true],
            "id":0
          }""".trim.replaceAll("\\s+","")  

    val txxReceipts = try {
      val rsp = requests.post(
        config.rpcUrl, 
        data = req,
        headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression)
      )
      val body = rsp.text()
      
      rsp.statusCode match {
        case 200 => //
          log.trace(s"${body}")
        case _ => 
          // retry
          log.error(s"RPC error: ${rsp.statusCode}: ${body}")
          throw new RetryException(s"${rsp.statusCode}")
      }
                      
      val blocks = parseBlock(body)
      if(! blocks.isEmpty) {
        val rpcBlock = blocks.head
        Some((rpcBlock, decodeTransactions(rpcBlock)(config,config.rpcUrl)))
      } else 
        None

    } catch {
      case e:Exception =>
        log.error(s"failed to decode block: '${req}'",e)
        None
    }

    txxReceipts.map { case (rpcBlock, (txx, _)) =>
      convertTransaction(toBlock(rpcBlock)(config), txx)
    }.getOrElse(Seq.empty)
  }

  def convertTransaction(block:eth.Block,txx:Seq[eth.Transaction]):Seq[T]

  def parse(data:String):Seq[RpcSubscriptionHeadResult] = {
    val h = parseHead(data)
    if(h.isDefined) {
      latestTs.set(EthUtil.toLong(h.get.timestamp) * 1000L)
      Seq(h.get)
    } else 
      Seq.empty
  }
  
}

