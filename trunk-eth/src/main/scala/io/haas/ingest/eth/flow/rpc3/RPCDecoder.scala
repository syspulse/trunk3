package io.haas.ingest.eth.flow.rpc3

import java.util.concurrent.atomic.AtomicLong
import scala.jdk.CollectionConverters._
import scala.concurrent.duration.{Duration,FiniteDuration}
import com.typesafe.scalalogging.Logger

import com.github.tototoshi.csv._

import io.syspulse.skel.config._
import io.syspulse.skel.util.Util
import io.syspulse.skel.config._
import io.syspulse.skel.ingest._

import io.syspulse.skel.blockchain.tron.TronUtil

import spray.json._
import DefaultJsonProtocol._
import java.util.concurrent.TimeUnit

import io.haas.ingest.eth._

import io.haas.core.RetryException
import io.haas.ingest.eth.flow.rpc3._
import io.haas.ingest.eth.flow.rpc3.EthRpcJson._

import io.haas.ingest.Decoder
import io.syspulse.skel.util.DiffSet
import io.haas.ingest.Config
import io.syspulse.skel.blockchain.eth.EthUtil

import io.syspulse.skel.service.JsonCommon

trait RPCDecoder[T] extends Decoder[T,RpcBlock,RpcTx,RpcTokenTransfer,RpcLog,RpcTx] with JsonCommon {
  val log = Logger(s"${this}")
  
  import EthRpcJson._
  import TxJson._
  import BlockJson._
  import TokenTransferJson._
  import LogJson._
    
  def parseBlock(data:String):Seq[RpcBlock] = {
    if(data.isEmpty()) return Seq()
    
    // only JSON is supported
    if(data.stripLeading().startsWith("{")) {
      
      val block = try {
        data.parseJson.convertTo[RpcBlock]
      } catch {
        case e:Exception => 
          log.error(s"failed to parse: '${data}'",e)
          //log.error(s"failed to parse: '${data}'")
          throw new RetryException(s"failed to parse: '${data}'")          
      }

      if(! block.result.isDefined) {
        log.info(s"block not found: '${data}'")          
        throw new RetryException(s"block not found: '${data.strip}'")
      } 
      
      Seq(block)
      
    } else {
      log.error(s"failed to parse: '${data}'")
      throw new RetryException(s"failed to parse: '${data}'")        
      //Seq.empty
    }        
    
  }

  def parseTransaction(data:String):Seq[RpcTx] = parseTx(data) 

  def parseTx(data:String):Seq[RpcTx] = {
    if(data.isEmpty()) return Seq()
    
      // Only Json from Block is supported
    if(data.stripLeading().startsWith("{")) {
      val block = try {
        data.parseJson.convertTo[RpcBlock]
      } catch {
        case e:Exception => 
          log.error(s"failed to parse: '${data}'",e)
          throw new RetryException(s"failed to parse: '${data}'")          
      }

      if(! block.result.isDefined) {
        log.info(s"block not found: '${data}'")          
        throw new RetryException(s"block not found: '${data.strip}'")
      } 
              
      block.result.get.transactions.toIndexedSeq

    } else {
      log.error(s"failed to parse: '${data}'")
      throw new RetryException(s"failed to parse: '${data}'")        
      //Seq.empty
    }    
  }
  
  def parseTokenTransfer(data:String):Seq[RpcTokenTransfer] = {
    Seq()
  }

  
  def parseEventLog(data:String):Seq[RpcLog] = {
    Seq()
  }

  var pendingDiff = new DiffSet[RpcTxRaw](Set())
  var queuedDiff = new DiffSet[RpcTxRaw](Set())

  def decodeMempoolTx(raw:RpcTxRaw,ts:Long,pool:String):MempoolTx = 
    MempoolTx(
      ts,
      pool,
      raw.blockHash,
      raw.blockNumber,
      raw.from: String,
      java.lang.Long.parseLong(raw.gas.drop(2),16),
      raw.gasPrice.map(v => BigInt(Util.unhex(v))),
      raw.maxFeePerGas.map(v => BigInt(Util.unhex(v))),
      raw.maxPriorityFeePerGas.map(v => BigInt(Util.unhex(v))),
      raw.hash,
      EthUtil.toOption(raw.input),

      //java.lang.Long.parseLong(raw.nonce.drop(2),16),
      EthUtil.toBigInt(raw.nonce),
      
      raw.to,
      i = raw.transactionIndex,
      v = Some(BigInt(Util.unhex(raw.value))),
      typ = Integer.parseInt(raw.`type`.drop(2),16).toByte,
      // this.accessList,
      chid = raw.chainId.map(v => Integer.parseInt(v.drop(2),16)),
      sig = raw.v.map(_ => s"${Integer.parseInt(raw.v.get.drop(2),16).toByte}:${raw.r.get}:${raw.s.get}")
  )

  def parseMempool(data:String,delta:Boolean=true):Seq[MempoolTx] = {
    if(data.isEmpty()) return Seq()
    try {
      if(data.stripLeading().startsWith("{")) {
        try {
          val ts = System.currentTimeMillis
          val result = data.parseJson.convertTo[RpcTxPoolResult]
          val txpool =  result.result
          
          val pending = txpool.pending.values.map(_.values).flatten
          val queued = txpool.queued.values.map(_.values).flatten
          log.debug(s"pending=${pending}")
          log.debug(s"queued=${queued}")
          
          val (pendingNew,pendingOld,pendingOut,queuedNew,queuedOld,queuedOut) = 
          if(delta) {
            val pendingSet:Set[RpcTxRaw] = pending.toSet
            val queuedSet:Set[RpcTxRaw] = queued.toSet
            
            val (pendingNew,pendingOld,pendingOut) = pendingDiff.diff(pendingSet)
            val (queuedNew,queuedOld,queuedOut) = queuedDiff.diff(queuedSet)
            
            (pendingNew.toSeq,pendingOld.toSeq,pendingOut.toSeq,
             queuedNew.toSeq,queuedOld.toSeq,queuedOut.toSeq)
          
          } else {
            (pending.toSeq,Seq(),Seq(),
            queued.toSeq,Seq(),Seq())
          }

          log.info(s"pending=[${pendingNew.size},${pendingOld.size},${pendingOut.size}],queued=[${queuedNew.size},${queuedOld.size},${queuedOut.size}]")
          
          pendingNew.map(raw => decodeMempoolTx(raw,ts,"pending")) ++ queuedNew.map(raw => decodeMempoolTx(raw,ts,"queued"))

        } catch {
          case e:Exception => 
            log.error(s"failed to parse: '${data}'",e)
            Seq()
        }
      } else {
        val m = data.split(",",-1).toList match {
          case rpc :: id :: result :: Nil => 
            log.error(s"not implemented: '${data}'")
            None
          case _ => {
            log.error(s"failed to parse: '${data}'")
            None
          }
        }
        m.toSeq
      }
    } catch {
      case e:Exception => 
        log.error(s"failed to parse: '${data}'",e)
        Seq()
    }
  }

  def parseMempoolWS(data:String,delta:Boolean=true):Seq[RpcWsMempoolResult] = {
    if(data.isEmpty()) return Seq()
    try {
      if(data.stripLeading().startsWith("{")) {
        try {
          val result = data.parseJson.convertTo[RpcWsMempoolResult]
          Seq(result)          

        } catch {
          case e:Exception => 
            // check if it is a result
            try {
              data.parseJson.convertTo[RpcResult]
              // ignore subscription result
              Seq()
            } catch {
              case e:Exception => 
                log.error(s"failed to parse: '${data}'",e)
                Seq()
            }            
        }
      } else {
        val m = data.split(",",-1).toList match {
          case rpc :: id :: result :: Nil => 
            log.error(s"not implemented: '${data}'")
            None
          case _ => {
            log.error(s"failed to parse: '${data}'")
            None
          }
        }
        m.toSeq
      }
    } catch {
      case e:Exception => 
        log.error(s"failed to parse: '${data}'",e)
        Seq()
    }
  }

  def traceMempoolTx(txHash: String)(implicit config:Config): Vector[CallTrace] = {    
  //   val block = tx.b match {
  //     case Some(n) => s"0x${n.toHexString}"
  //     case None => "latest"
  //   }

  //   val json = s"""{"jsonrpc":"2.0","method":"debug_traceCall",
  //     "params":[
  //       {
  //         "from":"${tx.from}",
  //         "to":"${tx.to.getOrElse("")}",
  //         "gas":"0x${tx.gas.toHexString}",
  //         "gasPrice":"0x${tx.fee.getOrElse(BigInt(0)).bigInteger.toString(16)}",
  //         "value":"${tx.v}",
  //         "data":"${tx.inp}"
  //       }, 
  //       "${block.toString}",
  //       {
  //         "tracer":"prestateTracer",
  //         "tracerConfig":{
  //           "diffMode":true
  //         }
  //       }
  //     ],
  //     "id": ${tx.ts}}
  //     """.trim.replaceAll("\\s+","")

  //   val rsp = requests.post(config.rpcUrl, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))
  //   val body = rsp.text()
  //   log.info(s"body=${body}")
  //   body
  // }

    var errState = false
    var errCall = false

    val tx = {
      val json = s"""{"jsonrpc":"2.0","method":"eth_getTransactionByHash","params":["${txHash}"],"id": ${System.currentTimeMillis}}"""
      val rsp = requests.post(config.rpcUrl, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))
      val body = rsp.text()    
      //log.debug(s"body=${body}")
      val r = try {
        body.parseJson.convertTo[RpcMempoolTransactionResult]
      } catch {
        case e:Exception => 
          log.error(s"failed to parse: '${body}'",e)
          return Vector.empty
      }
      if(! r.result.isDefined) {
        log.debug(s"eth_getTransactionByHash: ${txHash}: ${body}")
        return Vector.empty
      }

      r.result.get
    }

    // collect States    
    val state:Option[RpcTraceStates] = {
      val json = s"""{"jsonrpc":"2.0","method":"debug_traceCall",
        "params":[
          {
            "from":"${tx.from}",
            "to":${if(tx.to.isDefined) "\""+tx.to.get+"\"" else "null"},
            "gas":"${tx.gas}",
            "gasPrice":"${tx.gasPrice}",
            "value":${if(tx.value.isDefined) "\""+tx.value.get+"\"" else "null"},
            "data":${if(tx.input.isDefined) "\""+tx.input.get+"\"" else "null"}
          },
          "latest",
          {
            "tracer":"prestateTracer",
            "tracerConfig":{
              "diffMode":true
            }
          }
        ],
        "id": ${System.currentTimeMillis}}
        """.trim.replaceAll("\\s+","")
      
      val rsp = requests.post(config.rpcUrl, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))
      val body = rsp.text()
      log.debug(s"body=${body}")

      if(body.contains(""""code":-32000""")) {
        errState = true
        log.debug(s"debug_traceCall: ${txHash}: ${body}")
        None
      } else {

        try {
          val r = body.parseJson.convertTo[RpcTraceStateResult]
          r.result
        } catch {
          case e:Exception => 
            errState = true
            log.error(s"failed to parse: '${body}'",e)
            None
        }              
      }
    }

    // // https://docs.alchemy.com/reference/debug-tracetransaction
    // val call:Option[RpcTraceCall] = {
    //   val json = s"""{"jsonrpc":"2.0","method":"debug_traceTransaction",
    //     "params":[
    //       {
    //         "${txHash}",
    //         {
    //           "tracer":"callTracer"              
    //         }
    //       }
    //     ],
    //     "id": ${System.currentTimeMillis}}
    //     """.trim.replaceAll("\\s+","")

    //   //log.debug(s"${json}")

    //   val rsp = requests.post(config.rpcUrl, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))
    //   val body = rsp.text()
    //   log.debug(s"body=${body}")

    //   if(body.contains(""""code":-32""")) {
    //     err = true
    //     log.debug(s"debug_traceTransaction: ${txHash}: ${body}")
    //     None
    //   } else {
        
    //     try {
    //       val r = body.parseJson.convertTo[RpcTraceCallResult]
    //       r.result
    //     } catch {
    //       case e:Exception => 
    //         err = true
    //         log.error(s"failed to parse: '${body}'",e)
    //         None
    //     }        
    //   }
    // }

    // if(err) {
    //   return Vector.empty
    // }
    
    // Vector(
    //   CallTrace(ts = System.currentTimeMillis(),hash = tx.hash, state = state, call = call)
    // )
  
    val call:Option[RpcTraceCall] = {
      val json = s"""{"jsonrpc":"2.0","method":"debug_traceCall",
        "params":[
          {
            "from":"${tx.from}",
            "to":${if(tx.to.isDefined) "\""+tx.to.get+"\"" else "null"},
            "gas":"${tx.gas}",
            "gasPrice":"${tx.gasPrice}",
            "value":${if(tx.value.isDefined) "\""+tx.value.get+"\"" else "null"},
            "data":${if(tx.input.isDefined) "\""+tx.input.get+"\"" else "null"}
          },
          "latest",
          {
            "tracer":"callTracer",
            "tracerConfig":{
              "withLogs":true
            }
          }
        ],
        "id": ${System.currentTimeMillis}}
        """.trim.replaceAll("\\s+","")
      
      val rsp = requests.post(config.rpcUrl, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))
      val body = rsp.text()
      log.debug(s"body=${body}")

      if(body.contains(""""code":-32""")) {
        errCall = true
        log.debug(s"debug_traceCall: ${txHash}: ${body}")
        None
      } else {

        try {
          val r = body.parseJson.convertTo[RpcTraceCallResult]
          r.result
        } catch {
          case e:Exception => 
            errCall = true
            log.error(s"failed to parse: '${body}'",e)
            None
        }        
      }
    }

    if(errState && errCall) {
      return Vector.empty
    }

    Vector(
      CallTrace(ts = System.currentTimeMillis(),hash = tx.hash, state = state, call = call)
    )
  }



  def parseHead(data:String):Option[RpcSubscriptionHeadResult] = {
    if(data.isEmpty()) return None
    
    // only JSON is supported
    if(data.stripLeading().startsWith("{")) {      
      val head = try {
        data.parseJson.convertTo[RpcSubscriptionHead]
      } catch {
        case e:Exception => 
          log.error(s"failed to parse: '${data}'",e)
          //log.error(s"failed to parse: '${data}'")
          throw new RetryException(s"failed to parse: '${data}'")          
      }

      if(head.result.isDefined) {
        // response to subscription, ignore
        return None
      }

      Some(head.params.get.result)
      
    } else {
      log.error(s"failed to parse: '${data}'")
      throw new RetryException(s"failed to parse: '${data}'")        
      //None
    }    
  }

  def formatAddr(addr:Option[String],fmt:String):Option[String] = { 
    if(!addr.isDefined) return None

    Option(formatAddr(addr.get,fmt))
  }

  def formatAddr(addr:String,fmt:String):String = {    
    if(addr == null) 
      return addr

    if(fmt.size == 0) 
      return addr

    fmt.charAt(0) match {
      case 'l' => addr.toLowerCase
      case 'u' => addr.toUpperCase
      case 't' => TronUtil.ethToTron(addr)
      case _ => addr
    }
  }

  // ---- Receipts --------------------------------------------------------------------------------------------------------------------------
  
  // legacy and very inefficient for the whole Block
  // However it is supported by 'anvil'
  def decodeReceiptsBatch(block: RpcBlock)(implicit config:Config,uri:String): Map[String,RpcReceipt] = {
    block.result.map(r => 
      decodeTxReceipts(r.transactions.map(_.hash).toIndexedSeq)
    ).getOrElse(Map())
  }

  def decodeTxReceipts(transactions: Seq[String])(implicit config:Config,uri:String): Map[String,RpcReceipt] = {
    
    if(transactions.size == 0)
      return Map()
    
    val receiptBatch = if(config.receiptBatch == -1) transactions.size else config.receiptBatch
    val ranges = transactions.grouped(receiptBatch).toSeq

    val receiptMap = ranges.view.zipWithIndex.map{ case(range,i) => {      
      //log.debug(s"transactions: ${b.transactions.size}")
        
      if(range.size > 0) {
        if(i != 0) {
          Thread.sleep(config.receiptThrottle)
        }

        val json = 
          "[" + range.map( txHash => 
            s"""{"jsonrpc":"2.0","method":"eth_getTransactionReceipt","params":["${txHash}"],"id":"${txHash}"}"""
          ).mkString(",") +
          "]"
          .trim.replaceAll("\\s+","")
          
        try {
          val receiptsRsp = requests.post(uri, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))        
          val receipts:Seq[(String,RpcReceipt)] = receiptsRsp.statusCode match {
            case 200 =>
              
              val batchRsp = receiptsRsp.text()//receiptsRsp.data.toString
              
              try {
                if(batchRsp.contains("""error""") && batchRsp.contains("""code""")) {
                  throw new Exception(s"${batchRsp}")
                }
                              
                val batchReceipts = batchRsp.parseJson.convertTo[List[RpcReceiptResultBatch]]

                val rr:Seq[RpcReceipt] = batchReceipts.flatMap { r => 
                  
                  if(r.result.isDefined) {
                    Some(r.result.get)
                  } else {
                    log.warn(s"could not get receipt: tx=${r.id}: ${r}")
                    None
                  }
                }
                
                rr.map( r => r.transactionHash -> r).toSeq              

              } catch {
                case e:Exception =>
                  log.error(s"could not parse receipts batch: ${receiptsRsp}",e)
                  Seq()
              }
            case _ => 
              log.warn(s"could not get receipts batch: ${receiptsRsp}")
              Seq()
          }
          receipts
        } catch {
          case e:Exception =>
            log.error("failed to get receipts",e)
            Map()
        }

      } else
        Map()  
    }}.flatten.toMap 
    
    receiptMap
  }

  // --- Receipts via one call
  def decodeReceiptsBlock(block: RpcBlock)(implicit config:Config,uri:String): Map[String,RpcReceipt] = {
    val b = block.result.get

    if(b.transactions.size == 0)
      return Map()
            
    val receiptMap = {      
      //log.debug(s"transactions: ${b.transactions.size}")        

      val id = b.number
      val json =  s"""{"jsonrpc":"2.0","method":"eth_getBlockReceipts","params":["${b.number}"],"id":"${id}"}"""
        .trim.replaceAll("\\s+","")
        
      try {
        val receiptsRsp = requests.post(uri, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))
        val receipts:Seq[(String,RpcReceipt)] = receiptsRsp.statusCode match {
          case 200 =>
            
            val rsp = receiptsRsp.text()
            
            try {
              if(rsp.contains("""error""") && rsp.contains("""code""")) {
                throw new Exception(s"${b.number}: ${rsp}")
              }
            
              rsp.parseJson.convertTo[RpcBlockReceiptsResult].result match {
                case Some(rr) => rr.map( r => r.transactionHash -> r).toSeq
                case None => Seq()
              }              

            } catch {
              case e:Exception =>
                log.error(s"failed to parse receipts: ${b.number}: ${receiptsRsp}: rsp=${rsp}",e)
                Seq()
            }
          case _ => 
            log.warn(s"failed to get receipts: ${b.number}: ${receiptsRsp}")
            Seq()
        }
        receipts
      } catch {
        case e:Exception =>
          log.error(s"failed to get block receipts: ${b.number}",e)
          Map()
      }

    }.toMap 

    // if(receiptMap.size == b.transactions.size) {
    //   // commit cursor only if all transactions receipts recevied !
    //   cursor.commit(toLong(b.number))
    // }

    receiptMap
  }

  def decodeReceiptsEmpty(block: RpcBlock)(implicit config:Config,uri:String): Map[String,RpcReceipt] = {
    block.result.map(r => 
      r.transactions.map(tx => {
        val receipt = RpcReceipt(
          blockHash = r.hash,
          blockNumber = r.number,
          transactionHash = tx.hash,
          transactionIndex = tx.transactionIndex,
          status = Some("0x1"),
          logs = Array(),
          logsBloom = r.logsBloom,
          effectiveGasPrice = tx.gasPrice,
          from = tx.from,
          to = tx.to,
          contractAddress = tx.to,
          gasUsed = tx.gas,
          cumulativeGasUsed = tx.gas,
          timestamp = Some(EthUtil.toLong(r.timestamp)),
          `type` = Some("0x0")
        )
        tx.hash -> receipt
      }).toMap
    ).getOrElse(Map())
  }

  def decodeReceipts(block: RpcBlock)(implicit config:Config,uri:String): Map[String,RpcReceipt] = {    
    if(config.receiptDelay > 0L) {
      // ATTENTION: Sleep inside Akka stream Thread !
      Thread.sleep(config.receiptDelay)
    }

    config.receiptRequest match {
      case "block" => decodeReceiptsBlock(block)
      case "batch" => decodeReceiptsBatch(block)
      case "empty" => decodeReceiptsEmpty(block)
      case _ => decodeReceiptsBlock(block)
    }
  }

  def toTransaction(block: RpcBlock,tx: RpcTx, receipt: Option[RpcReceipt], logs: Array[RpcLog])(fmtAddr:String): Transaction = {
    val transaction_index = EthUtil.toLong(tx.transactionIndex).toInt
    
    val b = block.result.get
    val ts = EthUtil.toLong(b.timestamp)
    val block_number = EthUtil.toLong(b.number)

    Transaction(
      ts * 1000L,
      transaction_index,
      tx.hash,
      block_number,

      formatAddr(tx.from,fmtAddr),
      formatAddr(tx.to,fmtAddr),
      
      EthUtil.toLong(tx.gas),
      tx.gasPrice.map(EthUtil.toBigInt(_)),
      tx.input,
      EthUtil.toBigInt(tx.value),

      EthUtil.toBigInt(tx.nonce),
      
      tx.maxFeePerGas.map(EthUtil.toBigInt(_)), //tx.max_fee_per_gas,
      tx.maxPriorityFeePerGas.map(EthUtil.toBigInt(_)), //tx.max_priority_fee_per_gas, 

      tx.`type`.map(r => EthUtil.toLong(r).toInt),

      receipt.map(r => EthUtil.toLong(r.cumulativeGasUsed)).getOrElse(0L), //0L,//tx.receipt_cumulative_gas_used, 
      receipt.map(r => EthUtil.toLong(r.gasUsed)).getOrElse(0L), //0L,//tx.receipt_gas_used, 
      receipt.map(r => formatAddr(r.contractAddress,fmtAddr)).flatten, //tx.receipt_contract_address, 
      Some(b.receiptsRoot), //tx.receipt_root, 
      receipt.flatMap(r => r.status.map(EthUtil.toLong(_).toInt)), //tx.receipt_status, 
      receipt.map(_.effectiveGasPrice.map(r => EthUtil.toBigInt(r))).flatten, //tx.receipt_effective_gas_price

      logs = Some(logs.map( r => {
        LogTx(
          EthUtil.toLong(r.logIndex).toInt,
          formatAddr(r.address,fmtAddr),
          r.data,
          r.topics
        )
      }))
    )
  }

  def toBlock(block: RpcBlock)(implicit config:Config): Block = {
    val b = block.result.get
    Block(
      EthUtil.toLong(b.number),
      b.hash,
      b.parentHash,
      b.nonce,
      b.sha3Uncles,
      b.logsBloom,
      b.transactionsRoot,
      b.stateRoot,
      b.receiptsRoot,
      formatAddr(b.miner,config.formatAddr),
      EthUtil.toBigInt(b.difficulty),
      b.totalDifficulty.map(EthUtil.toBigInt(_)),
      EthUtil.toLong(b.size),
      b.extraData,
      EthUtil.toLong(b.gasLimit),
      EthUtil.toLong(b.gasUsed),
      EthUtil.toLong(b.timestamp) * 1000L,
      b.transactions.size,
      b.baseFeePerGas.map(d => EthUtil.toLong(d))
    )
  }

  def decodeTransactions0[T](block: RpcBlock, process:(RpcBlock,RpcTx,Option[RpcReceipt],Array[RpcLog]) => T)(implicit config:Config,uri:String): (Seq[T],Seq[RpcReceipt]) = {
    val b = block.result.get
    // val ts = EthUtil.toLong(b.timestamp)
    val block_number = EthUtil.toLong(b.number)
    log.info(s"Block(${block_number},${b.transactions.size})")
      
    val receipts:Map[String,RpcReceipt] = decodeReceipts(block)
    
    val txx = b.transactions.toSeq
      .filter(tx => {
        // filter tx if fitler is specified
        config.filter.size == 0 || config.filter.contains(tx.hash)
      })
      .map { tx =>
        val receipt = receipts.get(tx.hash)
        val logs = receipts.get(tx.hash).get.logs

        process(block,tx,receipt,logs)
      }

    (txx,receipts.values.toSeq)
  }

  def decodeTransactions(block: RpcBlock)(implicit config:Config,uri:String): (Seq[Transaction],Seq[RpcReceipt]) = {
    decodeTransactions(block, (b, tx, receipt, logs) => toTransaction(b, tx, receipt, logs)(config.formatAddr))
  }

  def decodeTransactions(block: RpcBlock, toTx: (RpcBlock,RpcTx,Option[RpcReceipt],Array[RpcLog]) => Transaction)(implicit config:Config,uri:String): (Seq[Transaction],Seq[RpcReceipt]) = {
    val (txx0,receipts) = decodeTransactions0(block, toTx)
    val txx = txx0.map(tx => {
      if( config.cmd == "replay" && config.filter.size > 0) {
        // replay mode, fix index and count for tx to be recognized by Detectors (must be 1 in 1 block)
        tx.copy(i = 0)
      } else
        tx
    })

    (txx,receipts)
  }

  def decodeBlocks[B](transactions: Seq[String],process:(RpcTx) => B)(implicit config:Config,uri:String): Seq[B] = {
    if(transactions.size == 0)
      return Seq()
    
    val json = 
      "[" + transactions.map( txHash => 
        s"""{"jsonrpc":"2.0","method":"eth_getTransactionByHash","params":["${txHash}"],"id":"${txHash}"}"""
      ).mkString(",") +
      "]"
      .trim.replaceAll("\\s+","")
          
    try {
      val rsp = requests.post(uri, data = json,headers = Map("content-type" -> "application/json","accept-encoding" -> config.compression))
      val blocks:Seq[B] = rsp.statusCode match {
        case 200 =>
          val batchRsp = rsp.text()
          try {
            if(batchRsp.contains("""error""") && batchRsp.contains("""code""")) {
              throw new Exception(s"${rsp}")
            }
                          
            val batch = batchRsp.parseJson.convertTo[List[RpcTransactionsResult]]
            
            batch.flatMap(t => {
              t.result match {
                case Some(tx) => Some(process(tx))
                case None => None
              }
            })

          } catch {
            case e:Exception =>
              log.error(s"could not parse transactions batch: ${rsp}",e)
              Seq()
          }
        case _ => 
          log.warn(s"could not get transactions batch: ${rsp}")
          Seq()
      }

      blocks

    } catch {
      case e:Exception =>
        log.error("failed to get transactions",e)
        Seq()
    }
  }
}
