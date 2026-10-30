package io.haas.ingest.stellar

/* 
stellar://
stellar:testnet//
stellar:testnet//host:port/api
*/

object StellarURI {
  val PREFIX = "stellar"
  val PREFIX_TESTNET = "stellar:testnet://"
  val PREFIX_MAINNET = "stellar:mainnet://"
  val PREFIX_FUTURENET = "stellar:futurenet://"
  val DEFAULT_HOST_TESTNET = "https://horizon-testnet.stellar.org"
  val DEFAULT_HOST_MAINNET = "https://horizon.stellar.org"
  val DEFAULT_HOST_FUTURENET = "https://horizon-futurenet.stellar.org"
  def DEFAULT_HORIZON(netType:String) = s"https://horizon-${netType}.stellar.org"
}

case class StellarURI(uri0:String,apiSuffix:String="",apiKey:String="") {  

  private val (rUri:String,rNetType:String,ruser:Option[String],rpass:Option[String],rhost:String) = 
    parse(uri0)

  def uri:String = rUri
  def netType:String = rNetType     
  def user:Option[String] = ruser
  def pass:Option[String] = rpass
  def host:String = rhost   

  def parseCred(userPass:String) = userPass.split(":").toList match {
    case u :: p :: _ => (Some(u),Some(p))
    case u :: Nil => (Some(u),None)
    case _ => (None,None)
  }

  def parseNetType(netType:String) = netType.trim.toLowerCase match {
    case "mainnet" => StellarURI.DEFAULT_HOST_MAINNET
    case "testnet" => StellarURI.DEFAULT_HOST_TESTNET
    case "futurenet" => StellarURI.DEFAULT_HOST_FUTURENET
    case _ => StellarURI.DEFAULT_HORIZON(netType)
  }

  def parseApiToken(apiKey:String) = if(apiKey.trim.isEmpty()) "" else "/"+apiKey
    
  def parse(uri:String):(String,String,Option[String],Option[String],String) = {
    val (ntype,user,pass,hostUrl) = uri.split("://|[@:]").toList  match {
      
      case StellarURI.PREFIX :: ntype :: user :: pass :: host :: portUrl :: Nil => 
        (ntype,Some(user),Some(pass),host + portUrl)

      case StellarURI.PREFIX :: ntype :: user :: pass :: hostUrl :: Nil => 
        (ntype,Some(user),Some(pass),hostUrl)
      
      case StellarURI.PREFIX :: ntype :: hostPortUrl :: Nil =>
        (ntype,None,None,hostPortUrl)

      case StellarURI.PREFIX :: ntype :: Nil => 
        (ntype,None,None,"")

      case StellarURI.PREFIX :: Nil => 
        ("mainnet",None,None,"")

      case _ => 
        ("mainnet",None,None,uri)
    }

    val u = if(hostUrl.isEmpty) s"${parseNetType(ntype)}${parseApiToken(apiKey)}" else hostUrl+parseApiToken(apiKey)
    (u,ntype,user,pass,hostUrl)
  }
}