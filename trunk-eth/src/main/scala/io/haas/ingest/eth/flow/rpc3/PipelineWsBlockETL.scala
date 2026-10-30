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
import io.haas.ingest.eth._
import io.haas.ingest.eth

import io.syspulse.skel.blockchain.eth.EthUtil

import io.haas.core.RetryException

import io.haas.ingest.ext.{Tx,Block,Log => ExtLog}
import io.haas.ingest.eth.flow.etl.EtlJson._

import io.haas.ingest.eth.flow.rpc3.EthRpcJson._
import io.haas.ingest.PipelineIngest

class PipelineWsBlockETL(config:Config) extends PipelineWsHead[Block,Tx](config) {

  def convert(b:RpcSubscriptionHeadResult):Block = {
    val blk = Block(
      EthUtil.toLong(b.number),
      b.hash,
      b.parentHash,
      b.nonce,
      b.sha3Uncles,        
      b.logsBloom,
      b.transactionsRoot,
      b.stateRoot,        
      b.receiptsRoot,
      formatAddr(b.miner.getOrElse(""),config.formatAddr),
      
      EthUtil.toBigInt(b.difficulty),
      b.totalDifficulty.map(EthUtil.toBigInt(_)),
      0L, //EthUtil.toLong(b.size), // size Unknown

      b.extraData, 
          
      EthUtil.toLong(b.gasLimit), 
      EthUtil.toLong(b.gasUsed), 
      EthUtil.toLong(b.timestamp) * 1000L, 
      -1, //b.transactions.size,  // FIX ME ! transactions number need to be retrieved
      b.baseFeePerGas.map(d => EthUtil.toLong(d)),
      
      // TODO: Add to Blocks !
      // b.withdrawalsRoot,
      // b.blobGasUsed,
      // b.blobGasPrice,
      // b.withdrawals
    )

    blk
  }

  def transform(b: Block): Seq[Block] = {
    Seq(b)
  }

  def convertTransaction(block:eth.Block,txx:Seq[eth.Transaction]):Seq[Tx] = {
    txx.map(t => Tx(
      t.hash,
      t.non,
      t.i,
      t.from,
      t.to,
      t.v,
      t.gas,
      t.p,
      t.inp,
      t.fee,
      t.tip,
      t.typ,
      t.used2,
      t.used,
      t.con,
      t.root,
      t.st,
      t.p0,
      block = Block(
        number = block.i,
        hash = block.hash,
        parent_hash = block.phash,
        nonce = block.non,
        sha3_uncles = block.uncl,
        logs_bloom = block.bloom,
        transactions_root = block.txrt,
        state_root = block.strt,
        receipts_root = block.rert,
        miner = block.miner,
        difficulty = block.dif,
        total_difficulty = block.dif0,
        size = block.sz,
        extra_data = block.data,
        gas_limit = block.gas,
        gas_used = block.used,
        timestamp = block.ts,
        transaction_count = block.txn,
        base_fee_per_gas = block.fee,
      ),
      t.logs.map(_.map(log => ExtLog(log.i, log.contract, log.data, log.topics))).getOrElse(Array.empty),
      sim = config.sim
    ))
  }
}
