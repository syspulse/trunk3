package io.haas.ingest.stellar.flow.horizon

import java.util.concurrent.atomic.AtomicLong
import io.syspulse.skel.ingest.flow.Flows

import scala.jdk.CollectionConverters._
import scala.concurrent.duration.{Duration,FiniteDuration}
import com.typesafe.scalalogging.Logger

import akka.util.ByteString
import akka.http.scaladsl.model.{HttpRequest,HttpMethods,HttpEntity,ContentTypes}
import akka.http.scaladsl.model.headers.Accept
import akka.http.scaladsl.model.MediaTypes
import akka.http.scaladsl
import akka.stream.scaladsl.Source
import akka.stream.scaladsl.Flow

import io.prometheus.client.CollectorRegistry
import io.prometheus.client.Counter

import io.syspulse.skel
import io.syspulse.skel.config._
import io.syspulse.skel.util.Util
import io.syspulse.skel.config._

import io.syspulse.skel.ingest._
import io.syspulse.skel.ingest.store._
import io.syspulse.skel.ingest.flow.Pipeline

import spray.json._
import DefaultJsonProtocol._

import com.github.mjakubowski84.parquet4s.{ParquetRecordEncoder,ParquetSchemaResolver}

import java.util.concurrent.TimeUnit

import io.haas.ingest.stellar.flow.horizon._
import io.haas.ingest.stellar.flow.horizon.StellarRpcJson._

import io.haas.ingest.stellar.StellarURI
import io.haas.ingest.PipelineIngest
import io.haas.ingest.stellar

import io.haas.ingest.Config

import akka.actor.typed.ActorSystem
import akka.stream.RestartSettings
import scala.util.control.NoStackTrace
import requests.Response
import akka.stream.scaladsl.Sink

import io.haas.core.RetryException
import io.haas.ingest.CursorBlock
import io.haas.reorg.{ReorgBlock,ReorgBlock1,ReorgBlock2}
import akka.stream.Attributes

// ATTENTION !!!
// throttle is overriden in Config to support batchable retries !
abstract class PipelineStellar[T,O <: skel.Ingestable,E <: skel.Ingestable](config:Config)
                                                                       (implicit fmt:JsonFormat[E],parqEncoders:ParquetRecordEncoder[E],parsResolver:ParquetSchemaResolver[E])
  extends PipelineIngest[T,O,E](config.copy(throttle = 0L))(fmt,parqEncoders,parsResolver) with StellarDecoder[E] {

  import StellarRpcJson._

  val cursor = new CursorBlock("BLOCK-stellar")(config) 
  implicit val uri:StellarURI = StellarURI(config.feed,config.apiToken)

  val txLimit = config.options.getOrElse("txLimit","-1").toInt
  val includeFailed = config.options.get("includeFailed").map(_.toBoolean)
  
  private val rpcHeaders: Map[String, String] = Map(
    "content-type" -> "application/json",
    // Ask server to gzip responses (requests-scala will transparently decompress).
    "accept-encoding" -> config.compression
  )
    
  override def source(feed:String) = {
    feed.split("://|:").toList match {
      case ("http" | "https" | StellarURI.PREFIX | StellarURI.PREFIX_TESTNET | StellarURI.PREFIX_MAINNET | StellarURI.PREFIX_FUTURENET) :: _ => 
        
        //log.info(s"uri=${uri.uri}")
        val blockStr = setCursorBlock(cursor,(txs: Seq[String]) => throw new Exception("not implemented"))
        
        // val blockStr = 
        //   (config.block.split("://").toList match {
        //     // start from latest and save to file
        //     case "latest" :: file :: Nil => cursor.setFile(file).read()
        //       "latest"
        //     case "last" :: file :: Nil => cursor.setFile(file).read()
        //       "latest"
        //     case "latest" :: Nil =>  // use default file
        //       cursor.setFile("").read()
        //       "latest"

        //     case "file" :: file :: Nil => cursor.setFile(file).read()
        //     case "file" :: Nil => cursor.read()

        //     case "list" :: file :: Nil => 
        //       val data = os.read(os.Path(file,os.pwd))
        //       val list = data.split("[\\n,]").filter(!_.isBlank).map(_.toLong)
        //       cursor.setList(list.toSeq)
        //       list.head.toString

        //     // start block and save to file (10://file.txt)
        //     case block :: file :: Nil => cursor.setFile(file).read(); 
        //       block

        //     case _ => config.block
        //   })


        val blockStart:Long = blockStr.strip match {
          case "latest" =>
            val rsp = requests.get(uri.uri,
              headers = Seq(("Content-Type","application/json"))
            )
            
            if(rsp.statusCode != 200) {
              log.error(s"failed to get latest block: ${rsp}")
              0
            } else {
              val r = ujson.read(rsp.text())
              val total = r.obj("core_latest_ledger").num.toLong
              total - 1
            }
          case hex if hex.startsWith("0x") =>
            val index = java.lang.Long.parseLong(hex.drop(2),16).toLong
            index
          case dec =>
            val index = dec.toLong
            index
        }
        
        val blockEnd = config.blockEnd match {
          case "" => 
            cursor.blockEnd
            //Int.MaxValue
          case "latest" => blockStart
          case hex if hex.startsWith("0x") =>
            java.lang.Long.parseLong(hex,16).toInt
          case _ @ dec =>
            dec.toLong
        }

        cursor.init(blockStart - config.blockLag, blockEnd)
                   
        log.info(s"cursor: ${cursor}")        

        val sourceTick = Source.tick(
          FiniteDuration(10,TimeUnit.MILLISECONDS), 
          FiniteDuration(config.throttle,TimeUnit.MILLISECONDS),
          s"${uri.uri}"
        )
        
        // ------- Flow ------------------------------------------------------------------------------------        
        sourceTick
          .map(h => {
            log.debug(s"Cron --> ${uri.uri}")

            // request latest block to know where we are from current
            val rsp = try {
              requests.get(uri.uri,headers = Seq(("Content-Type","application/json")))
            } catch {
              case e:Exception =>
                log.error(s"failed to get latest block: ${e}")
                throw e
            } 

            log.debug(s"rsp=${rsp.statusCode}: ${rsp.text()}")
            
            val lastBlock = if(rsp.statusCode != 200) {
              log.error(s"failed to get latest block: ${rsp}")
              0
            } else {
              val r = ujson.read(rsp.text())
              val total = r.obj("core_latest_ledger").num.toLong
              total - 1
            }
                        
            val currentBlock = cursor.get()
            log.info(s"Cursor: last=${lastBlock}, current=${currentBlock}, distance=${lastBlock - currentBlock}, lag=${config.blockLag}, reorg=${config.blockReorg}")
            lastBlock - config.blockLag
          })
          .map(lastBlock => {
            // ATTENTION:
            // lag and reorg are not compatible !

            val bb = 
              if(cursor.blockList.size > 0) {
                // selected list
                cursor.getList()
              }
              else
              if(config.blockReorg == 0 || cursor.get() < (lastBlock - config.blockReorg))              
                // normal fast operation or reorg before the tip
                cursor.get() to lastBlock
              else {
                // reorg is not supported for stellar
                //reorg.range(cursor.get(),lastBlock)
                log.warn(s"reorg is not supported for stellar: ${cursor.get()} -> ${lastBlock}")
                cursor.get() to lastBlock
              }
            
            bb.grouped(config.blockBatch)
            //bb.take(config.blockBatch)
          })
          // flatted seq of batchs to stream of batches
          .mapConcat(bb => bb)

          // limit flow by the specified end block
          .takeWhile(blocks => {
            //blocks.filter(_ <= blockEnd).size > 0
            blockEnd == Long.MaxValue ||
            blocks.size == 0 ||              
            blocks.find(_ <= blockEnd).isDefined
            
          })          
          .map( blocks => {

            // filter until the last block
            val blocks0 = blocks.filter(_ <= blockEnd)
            if(blocks0.size == 0) {
              Seq.empty
            } else {
              log.info(s"--> ${blocks0.toVector}")

              val blocks1 = if(cursor.last() != 0) 
                blocks0.filter(_ > cursor.last())
              else
                blocks0
              
              val blocks2 = if(blocks1.size != blocks0.size && cursor.last() != 0) {
                val blocksOld = blocks0.filter(_ < cursor.last())
                log.warn(s">>>> PAST=${blocksOld}: last=${cursor.last()}")
                blocks1
              } else
                blocks1

              val blocks = blocks2             

              // if limit is specified, take the last limit
              val blockForget = if(config.blockLimit > 0) 
                //blocks.takeRight(config.blockLimit) 
                blocks.take(config.blockLimit) 
              else 
                blocks

              blockForget
            }
          })
          .mapConcat(bb => bb)        
          .map(block => {

            try {
              val rsp = requests.get(uri.uri + s"/ledgers/${block}", 
                headers = Map("content-type" -> "application/json")
              )
              
              val body = rsp.text()
              rsp.statusCode match {
                case 200 => //
                  log.debug(body)
                case _ => 
                  // retry
                  log.error(s"RPC error: ${rsp.statusCode}: ${body}")
                  throw new RetryException("")
              }
              body

            } catch {
              case e:Exception => 
                log.error(s"failed to get block: ${block}",e)
                throw e
            }                          
          })
          .throttle(1,FiniteDuration(config.blockThrottle,TimeUnit.MILLISECONDS)) // throttle fast range group 
          .log(s"Source: feed=${feed}")
          .addAttributes(
            Attributes.logLevels(
              onElement = Attributes.LogLevels.Off,
              onFinish = Attributes.LogLevels.Warning,
              onFailure = Attributes.LogLevels.Error))          
          .map(b => ByteString(b))
      
      case _ => super.source(feed)
    }
  }

  
  /** Horizon max page size; paginate with `cursor` + `paging_token`, not numeric offsets. */
  private val MAX_PAGE = 200

  def decodeTransactions(b: StellarRpcBlock, limit: Int = txLimit, failed: Option[Boolean] = includeFailed): Seq[StellarRpcTransaction] = {
    val total = b.successful_transaction_count + b.failed_transaction_count
    if (total <= 0) Seq.empty
    else {
      val maxTx = if (limit > 0) math.min(limit, total) else total
      val baseUrl = uri.uri + s"/ledgers/${b.sequence}/transactions"

      @annotation.tailrec
      def fetch(cursor: Option[String], acc: Seq[StellarRpcTransaction]): Seq[StellarRpcTransaction] = {
        if (acc.size >= maxTx) acc.take(maxTx)
        else {
          val pageLimit = math.min(MAX_PAGE, maxTx - acc.size)
          val params =
            Seq(s"limit=$pageLimit", "order=asc") ++
              cursor.toSeq.map(c => s"cursor=$c") ++
              failed.toSeq.map(f => s"include_failed=$f")
          val url = baseUrl + "?" + params.mkString("&")

          log.debug(s"${b.sequence}/${cursor} => ${url}")
          val txRsp = requests.get(url, headers = rpcHeaders)
          log.debug(s"${txRsp}")

          val page: Seq[StellarRpcTransaction] = txRsp.statusCode match {
            case 200 =>
              try {
                txRsp.text().parseJson.convertTo[StellarRpcTransactions]._embedded.records.toSeq
              } catch {
                case e: Exception =>
                  log.error(s"could not parse tx: ${txRsp}", e)
                  Seq.empty
              }
            case _ =>
              log.warn(s"could not get transactions batch: ${txRsp}")
              Seq.empty
          }

          if (page.isEmpty) acc
          else {
            val merged = acc ++ page
            if (page.size < pageLimit) merged.take(maxTx)
            else 
              // ATTENTION: recursive call
              fetch(Some(page.last.paging_token), merged)
          }
        }
      }

      fetch(None, Seq.empty)
    }
  }
}
