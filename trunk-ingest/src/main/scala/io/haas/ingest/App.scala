package io.haas.ingest

import scala.util.{Success, Failure}
import scala.jdk.CollectionConverters._
import scala.concurrent.duration.{Duration,FiniteDuration}
import java.util.concurrent.TimeUnit
import scala.concurrent.{Awaitable, Await, ExecutionContext, Future}
import akka.actor.typed.scaladsl.Behaviors
import java.util.concurrent.Executors

import com.typesafe.scalalogging.Logger
import io.jvm.uuid._

import io.syspulse.skel
import io.syspulse.skel.util.Util
import io.syspulse.skel.config._

import io.syspulse.skel.ingest.flow.Pipeline
import io.haas.ingest.eth
import io.haas.ingest.icp
import io.haas.ingest.starknet
import io.haas.ingest.vechain
import io.haas.ingest.stellar
import io.haas.ingest.solana
import io.haas.ingest.bitcoin

import io.haas.intercept.store._
import io.haas.intercept.server.InterceptRoutes

object App extends skel.Server {
  
  def main(args:Array[String]):Unit = {
    //Console.err.println(s"args: '${args.mkString(",")}'")

    val d = Config()

    val c = Configuration.withPriority(Seq(
      new ConfigurationAkka,
      new ConfigurationProp,
      new ConfigurationEnv, 
      new ConfigurationArgs(args,"trunk3","0.14.0",
        ArgString('h', "http.host",s"listen host (def: ${d.host})"),
        ArgInt('p', "http.port",s"listern port (def: ${d.port})"),
        ArgString('u', "http.uri",s"api uri (def: ${d.uri})"),
        
        ArgString('f', "feed",s"Input Feed (def: ${d.feed})"),
        ArgString('_', "feed.tx",s"Tx Feed (def: ${d.feedTx})"),
        ArgString('_', "feed.block",s"Block Feed (def: ${d.feedBlock})"),
        ArgString('_', "feed.transfer",s"Token Transfer Feed (def: ${d.feedTransfer})"),
        ArgString('_', "feed.log",s"EventLog Feed (def: ${d.feedLog})"),
        ArgString('_', "feed.mempool",s"Mempool Feed (def: ${d.feedMempool})"),

        ArgString('o', "output",s"output (def=${d.output})"),        
        ArgString('_', "output.tx",s"Tx output (def: ${d.outputTx})"),
        ArgString('_', "output.block",s"Block output (def: ${d.outputBlock})"),
        ArgString('_', "output.transfer",s"Token Transfer output (def: ${d.outputTransfer})"),
        ArgString('_', "output.log",s"EventLog output (def: ${d.outputLog})"),
        ArgString('_', "output.mempool",s"Mempool output (def: ${d.outputMempool})"),

        ArgString('e', "entity",s"Ingest entity: (block,transaction,tx,block-tx,transfer,log|event) def=${d.entity}"),

        ArgLong('_', "limit",s"Limit for entities to output (def=${d.limit})"),
        ArgLong('_', "size",s"Size limit for output (def=${d.size})"),
        ArgLong('_', "freq",s"Frequency (def=${d.freq}"),
        ArgString('_', "delimiter","""Delimiter characteds (def: '\n'). Usage example: --delimiter=`echo -e $"\r"` """),
        ArgInt('_', "buffer",s"Frame buffer (Akka Framing) (def: ${d.buffer})"),
        ArgLong('_', "throttle",s"Throttle messages in msec (def: ${d.throttle})"),
        ArgString('_', "format",s"Format output (json,csv,log) (def=${d.format})"),
        ArgString('t', "filter",s"Filter (def='${d.filter}')"),
        
        // ArgString('_', "abi",s"directory with ABI jsons (format: NAME-0xaddress.json) (def=${d.abi}"),

        ArgString('d', "datastore",s"datastore dir (def: ${d.datastore})"),
        ArgString('_', "datastore.intercept",s"Intercept datastore dir (def: ${d.datastoreIntercept})"),

        ArgLong('_', "block.throttle",s"Throttle between block batches (e.g. (def: ${d.blockThrottle}))"),
        ArgString('_', "block",s"Ingest from this block [<number>,latest,list://,file://,rpc] (def: ${d.block})"),
        ArgString('_', "block.end",s"Ingest until this block (def: ${d.blockEnd})"),
        ArgInt('l', "lag",s"Blocks lag (def: ${d.blockLag})"),
        ArgInt('b', "batch",s"Blocks Batch (def: ${d.blockBatch})"),
        ArgInt('_', "reorg",s"Blocks Reorg depth (def: ${d.blockReorg})"),
        ArgInt('_', "block.limit",s"Block batch limit (def: ${d.blockLimit}))"),

        ArgInt('_', "receipt.batch",s"Receipt Batch size (def: ${d.receiptBatch})"),
        ArgLong('_', "receipt.throttle",s"Throttle between receipt batches in msec (def: ${d.receiptThrottle})"),
        ArgString('_', "receipt.request",s"Receipt request type [block,batch] (def: ${d.receiptRequest})"),
        ArgLong('_', "receipt.delay",s"Delay for Receipt request after block in msec (def: ${d.receiptDelay})"),

        ArgString('_', "api.token",s"API Token (def: ${d.apiToken})"),

        ArgString('a', "alert.output",s"Output for alerts (def=${d.alertOutput})"),
        
        ArgString('s', "script",s"Interceptor Script (def=${d.script})"),

        ArgString('_', "rpc.url",s"RPC Url (optional) (def=${d.rpcUrl})"),

        ArgLong('_', "timeout.idle",s"Idle timeout in msec (def: ${d.timeoutIdle})"),
        ArgInt('_', "thread.pool",s"Thread pool for Websockets (def: ${d.threadPool})"),

        ArgString('_', "format.addr",s"Format addresses (lower,upper,tron) (def: ${d.formatAddr})"),
        
        ArgString('_', "reorg.flow",s"Reorg engine (def: ${d.reorgFlow})"),
        ArgString('_', "reorg.file",s"Reorg file (def: ${d.reorgFile})"),

        ArgString('_', "sim",s"Simulation mode (def: ${d.sim})"),
        ArgString('_', "options",s"Options (def: ${d.options})"),

        ArgParam("<params>",""),

        ArgCmd("server",s"Server"),
        ArgCmd("stream",s"Ingest pipeline (requires -e <entity>)"),        
        ArgCmd("replay",s"Replay mode (requires -e <entity>) and --block/--filter"),

        ArgLogging(),
        ArgConfig(),
        
      ).withExit(1)
    )).withLogging()

    val config = Config(
      host = c.getString("http.host").getOrElse(d.host),
      port = c.getInt("http.port").getOrElse(d.port),
      uri = c.getString("http.uri").getOrElse(d.uri),
      
      feed = c.getString("feed").getOrElse(d.feed),
      output = c.getString("output").getOrElse(d.output),
      entity = c.getListString("entity",d.entity),
      
      feedBlock = c.getString("feed.block").getOrElse(d.feedBlock),
      feedTransaction = c.getString("feed.transction").getOrElse(d.feedTransaction),
      feedTransfer = c.getString("feed.transfer").getOrElse(d.feedTransfer),
      feedLog = c.getString("feed.log").getOrElse(d.feedLog),
      feedMempool = c.getString("feed.mempool").getOrElse(d.feedMempool),
      feedTx = c.getString("feed.tx").getOrElse(d.feedTx),

      outputBlock = c.getString("output.block").getOrElse(d.outputBlock),
      outputTx = c.getString("output.tx").getOrElse(d.outputTx),
      outputTransfer = c.getString("output.transfer").getOrElse(d.outputTransfer),
      outputLog = c.getString("output.log").getOrElse(d.outputLog),
      outputMempool = c.getString("output.mempool").getOrElse(d.outputMempool),

      limit = c.getLong("limit").getOrElse(d.limit),
      size = c.getLong("size").getOrElse(d.size),
      freq = c.getLong("freq").getOrElse(d.freq),
      delimiter = c.getString("delimiter").getOrElse(d.delimiter),
      buffer = c.getInt("buffer").getOrElse(d.buffer),
      throttle = c.getLong("throttle").getOrElse(d.throttle),
      format = c.getString("format").getOrElse(d.format),

      filter = c.getListString("filter",d.filter).map(_.toLowerCase()),
      //abi = c.getString("abi").getOrElse(d.abi),

      datastore = c.getString("datastore").getOrElse(d.datastore),
      datastoreIntercept = c.getString("datastore.intercept").getOrElse(d.datastoreIntercept),
                  
      blockThrottle = c.getLong("block.throttle").getOrElse(d.blockThrottle),      
      block = c.getString("block").getOrElse(d.block),
      blockEnd = c.getString("block.end").getOrElse(d.blockEnd),
      blockLag = c.getInt("lag").getOrElse(d.blockLag),
      blockBatch = c.getInt("batch").getOrElse(d.blockBatch),
      blockReorg = c.getInt("reorg").getOrElse(d.blockReorg),
      blockLimit = c.getInt("block.limit").getOrElse(d.blockLimit),
      
      receiptBatch = c.getInt("receipt.batch").getOrElse(d.receiptBatch),
      receiptThrottle = c.getLong("receipt.throttle").getOrElse(d.receiptThrottle),
      receiptRequest = c.getString("receipt.request").getOrElse(d.receiptRequest),
      receiptDelay = c.getLong("receipt.delay").getOrElse(d.receiptDelay),

      apiToken = c.getString("api.token").getOrElse(d.apiToken),

      alertOutput = c.getString("alert.output").getOrElse(d.alertOutput),
            
      script = c.getSmartString("script").getOrElse(d.script),

      rpcUrl = c.getSmartString("rpc.url").getOrElse(d.rpcUrl),

      timeoutIdle = c.getLong("timeout.idle").getOrElse(d.timeoutIdle),
      threadPool = c.getInt("thread.pool").getOrElse(d.threadPool),

      formatAddr = c.getString("format.addr").getOrElse(d.formatAddr),
      
      reorgFlow = c.getString("reorg.flow").getOrElse(d.reorgFlow),
      reorgFile = c.getString("reorg.file").getOrElse(d.reorgFile),

      sim = c.getSmartString("sim"),
      options = c.getMap("options",d.options),
      
      cmd = c.getCmd().getOrElse(d.cmd),
      params = c.getParams(),
    )

    Console.err.println(s"${config}")

    def orf(config:Config,feed1:String,feed2:String,out1:String,out2:String) = {
      val c0 = config
      val c1 = if(feed1!="") c0.copy(feed = feed1) else c0.copy(feed = feed2)
      val c2 = if(out1!="") c1.copy(output = out1) else c1.copy(output = out2)
      c2
    }
    
    val (r,pp) = config.cmd match {
      case "server" => 
        val store = config.datastoreIntercept.split("://").toList match {
          case "mem" :: Nil | "cache" :: Nil => new ScriptStoreMem()
          
          case _ => {
            Console.err.println(s"Unknown datastore: '${config.datastoreIntercept}'")
            sys.exit(1)
          }
        }

        //val p = new eth.flow.rpc3.PipelineTxETL(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output))
        val p = new eth.flow.rpc3.PipelineTx(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output))

        // Execution context for Websocket
        val ex: ExecutionContext = ExecutionContext.fromExecutor(Executors.newFixedThreadPool(config.threadPool))
        val r1 = run( config.host, config.port,config.uri,c,
          Seq(
            (InterceptRegistry(store),"InterceptRegistry",(r, ac) => {
              val intercept = new InterceptRoutes(r,p)(ac,config,ex)
              intercept
            })
          )
        )
        
        // start pipeline
        p.run()

        (r1,None)

      case "stream" | "replay" => 
        val pp:Seq[PipelineIngest[_,_,_]] = config.entity.flatMap( e => e match {
          case "raw" =>
            Some(new eth.flow.raw.PipelineRaw(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))

          // ethereum_etl compatible input !
          case "block.ethereum_etl" =>
            Some(new eth.flow.etl.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "transaction.ethereum_etl" =>
            Some(new eth.flow.etl.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTx,config.output)))          
          case "transfer.ethereum_etl" | "token.ethereum_etl" =>
            Some(new eth.flow.etl.PipelineTokenTransfer(orf(config,config.feedTransfer,config.feed,config.outputTransfer,config.output)))
          case "log.ethereum_etl" | "event.ethereum_etl" => 
            Some(new eth.flow.etl.PipelineLog(orf(config,config.feedLog,config.feed,config.outputLog,config.output)))
          case "tx.ethereum_etl" =>
            Some(new eth.flow.etl.PipelineTx(orf(config,config.feedTx,config.feed,config.outputTx,config.output)))
          
          // Lake format
          case "block.lake" =>
            Some(new eth.flow.lake.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "transaction.lake" =>
            Some(new eth.flow.lake.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "transfer.lake" | "token.lake" =>
            Some(new eth.flow.lake.PipelineTokenTransfer(orf(config,config.feedTransfer,config.feed,config.outputTransfer,config.output)))
          case "log.lake" | "event.lake" =>
            Some(new eth.flow.lake.PipelineEvent(orf(config,config.feedLog,config.feed,config.outputLog,config.output)))
          case "tx.lake" =>
            Some(new eth.flow.lake.PipelineTx(orf(config,config.feedTx,config.feed,config.outputTx,config.output)))
          
          // ICP Rosetta API
          case "block.icp.rosetta" =>
            Some(new icp.flow.rosetta.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "transaction.icp.rosetta" | "tx.icp.rosetta" =>
            Some(new icp.flow.rosetta.PipelineTansaction(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))

          // ICP Ledger API
          case "block.icp" =>
            Some(new icp.flow.ledger.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "transaction.icp" | "tx.icp" =>
            Some(new icp.flow.ledger.PipelineTransaction(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))

          // Starknet
          case "block.stark" | "block.starknet" =>
            Some(new starknet.flow.rpc.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "transaction.stark" |  "transaction.starknet" =>
            Some(new starknet.flow.rpc.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "tx.stark" | "tx.starknet" =>
            Some(new starknet.flow.rpc.PipelineTx(orf(config,config.feedTransaction,config.feed,config.outputTx,config.output)))

          // Vechain
          case "block.vechain" =>
            Some(new vechain.flow.rpc.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "transaction.vechain" =>
            Some(new vechain.flow.rpc.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "tx.vechain" =>
            Some(new vechain.flow.rpc.PipelineTx(orf(config,config.feedTransaction,config.feed,config.outputTx,config.output)))

          // Stellar
          case "block" if config.feed.startsWith(stellar.StellarURI.PREFIX) =>
            Some(new stellar.flow.horizon.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "block.stellar" =>
            Some(new stellar.flow.horizon.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "transaction" if config.feed.startsWith(stellar.StellarURI.PREFIX) =>
            Some(new stellar.flow.horizon.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "transaction.stellar" =>
            Some(new stellar.flow.horizon.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))          
          case "tx" if config.feed.startsWith(stellar.StellarURI.PREFIX) =>
            Some(new stellar.flow.horizon.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "tx.stellar" =>
            Some(new stellar.flow.horizon.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          // case "tx.stellar" =>
          //   Some(new stellar.flow.horizon.PipelineTx(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))

          // Solana
          case "block" if config.feed.startsWith(solana.SolanaURI.PREFIX) =>
            Some(new solana.flow.rpc.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "block.solana" =>
            Some(new solana.flow.rpc.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))          
          case "transaction" if config.feed.startsWith(solana.SolanaURI.PREFIX) =>
            Some(new solana.flow.rpc.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "transaction.solana" =>
            Some(new solana.flow.rpc.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "tx" if config.feed.startsWith(solana.SolanaURI.PREFIX) =>
            Some(new solana.flow.rpc.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "tx.solana" =>
            Some(new solana.flow.rpc.PipelineTx(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          
          case "ws.mempool" => 
            Some(new eth.flow.rpc3.PipelineWsMempoolTx(orf(config,config.feedMempool,config.feed,config.outputMempool,config.output)))
          case "ws.mempool.trace" => 
            Some(new eth.flow.rpc3.PipelineWsMempoolTxTrace(orf(config,config.feedMempool,config.feed,config.outputMempool,config.output)))

          case "ws.block" => 
            Some(new eth.flow.rpc3.PipelineWsBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "ws.transaction" => 
            Some(new eth.flow.rpc3.PipelineWsTransaction(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "ws.block_transaction" => 
            Some(new eth.flow.rpc3.PipelineWsBlockTransaction(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))

          case "mempool.hash" | "ws.mempool.hash" => 
            Some(new eth.flow.rpc3.PipelineWsMempoolHash(orf(config,config.feedMempool,config.feed,config.outputMempool,config.output)))

          case "block.btc" | "block.bitcoin" =>
            Some(new bitcoin.flow.rpc.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
          case "tx.btc" | "tx.bitcoin" =>
            Some(new bitcoin.flow.rpc.PipelineTx(orf(config,config.feedTx,config.feed,config.outputTx,config.output)))
          case "tx.extractor.btc" | "tx.extractor.bitcoin" =>
            Some(new bitcoin.flow.rpc.PipelineTxExt(orf(config,config.feedTx,config.feed,config.outputTx,config.output)))
          case "block.mini.btc" | "block.mini.bitcoin" =>
            import io.haas.ingest.bitcoin.flow.rpc.RpcJsonProtocol._            
            Some(new bitcoin.flow.rpc.PipelineRpcBlockMini(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))            

          // Standard Web3 RPC 
          case "block" | "block.eth" =>
            if(config.feed.startsWith("ws://") || config.feed.startsWith("wss://"))
              Some(new eth.flow.rpc3.PipelineWsBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))
            else
              Some(new eth.flow.rpc3.PipelineBlock(orf(config,config.feedBlock,config.feed,config.outputBlock,config.output)))

          case "tx" | "tx.eth" =>
            Some(new eth.flow.rpc3.PipelineTx(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "transaction" | "transaction.eth" =>
            Some(new eth.flow.rpc3.PipelineTransaction(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "log" | "event" | "log.eth" | "event.eth" =>
            Some(new eth.flow.rpc3.PipelineEvent(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "transfer" | "token" | "transafer.eth" | "token.eth" =>
            Some(new eth.flow.rpc3.PipelineTokenTransfer(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "tx.extractor" | "tx.ethereum" | "tx.etl" =>
            Some(new eth.flow.rpc3.PipelineTxETL(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))
          case "block.extractor" | "block.ethereum" | "block.etl" =>
            Some(new eth.flow.rpc3.PipelineBlockETL(orf(config,config.feedTransaction,config.feed,config.outputTransaction,config.output)))

          // Ethereum mempool
          case "mempool" => 
            if(config.feed.startsWith("ws://") || config.feed.startsWith("wss://")) 
              Some(new eth.flow.rpc3.PipelineWsMempoolTx(orf(config,config.feedMempool,config.feed,config.outputMempool,config.output)))
            else 
              Some(new eth.flow.rpc3.PipelineMempoolTx(orf(config,config.feedMempool,config.feed,config.outputMempool,config.output)))
                      
          case "mempool.trace" => 
            if(config.feed.startsWith("ws://") || config.feed.startsWith("wss://")) 
              Some(new eth.flow.rpc3.PipelineWsMempoolTxTrace(orf(config,config.feedMempool,config.feed,config.outputMempool,config.output)))
            else
              Some(new eth.flow.rpc3.PipelineMempoolTxTrace(orf(config,config.feedMempool,config.feed,config.outputMempool,config.output)))

          case _ => 
            Console.err.println(s"Uknown entity: '${e}'");
            sys.exit(1)
            None
        })

        // start all pipelines
        val ppr = pp.map( _.run())

        (ppr.head,Some(pp.head))
                      
    }
    
    Console.err.println(s"r=${r}")
    r match {
      case a:Future[_] => 
        //val rr = Await.result(a,FiniteDuration(1,TimeUnit.MINUTES))
        // Console.err.println(s"rr: ${rr}")
        implicit val ec: scala.concurrent.ExecutionContext = scala.concurrent.ExecutionContext.global
        a.asInstanceOf[Future[_]].onComplete {
          case Success(r) =>
            Console.err.println(s"r: ${r}")
          case Failure(e) =>
            Console.err.println(s"r: ${e}")
        }        
      
      case akka.NotUsed => 
      case _ => 
        
    }

    Console.err.println(s"Result: ${pp.map(_.countObj)}")
    // sys.exit(0)
  }
}