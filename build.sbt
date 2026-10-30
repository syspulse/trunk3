import scala.sys.process.Process
import Dependencies._
import com.typesafe.sbt.packager.docker.DockerAlias
import com.typesafe.sbt.packager.docker._

Global / onChangedBuildSource := ReloadOnSourceChanges

// https://www.scala-sbt.org/1.x/docs/Parallel-Execution.html#Built-in+Tags+and+Rules
Test / parallelExecution := true
//test / parallelExecution := false
// I am sorry sbt, this is stupid ->
// Non-concurrent execution is needed for Server with starting / stopping HttpServer
Global / concurrentRestrictions += Tags.limit(Tags.Test, 1)

licenses := Seq(("ASF2", url("https://www.apache.org/licenses/LICENSE-2.0")))

initialize ~= { _ =>
  System.setProperty("config.file", "conf/application.conf")
}

//fork := true
test / fork := true
run / fork := true
run / connectInput := true

// inject envs into tests
Test / envVars := sys.env.toMap

enablePlugins(JavaAppPackaging)
enablePlugins(DockerPlugin)
enablePlugins(AshScriptPlugin)
//enablePlugins(JavaAppPackaging, AshScriptPlugin)

// Huge Credits -> https://softwaremill.com/how-to-build-multi-platform-docker-image-with-sbt-and-docker-buildx
lazy val ensureDockerBuildx = taskKey[Unit]("Ensure that docker buildx configuration exists")
lazy val dockerBuildWithBuildx = taskKey[Unit]("Build docker images using buildx")
lazy val dockerBuildxSettings = Seq(
  ensureDockerBuildx := {
    if (Process("docker buildx inspect multi-arch-builder").! == 1) {
      Process("docker buildx create --use --name multi-arch-builder", baseDirectory.value).!
    }
  },
  dockerBuildWithBuildx := {
    streams.value.log("Building and pushing image with Buildx")
    dockerAliases.value.foreach(
      alias => Process("docker buildx build --platform=linux/arm64,linux/amd64 --push -t " +
        alias + " .", baseDirectory.value / "target" / "docker"/ "stage").!
    )
  },
  Docker / publish := Def.sequential(
    Docker / publishLocal,
    ensureDockerBuildx,
    dockerBuildWithBuildx
  ).value
)

val dockerRegistryLocal = Seq(
  dockerRepository := Some("$AWS_ACCOUNT.dkr.ecr.${AWS_REGION}.amazonaws.com"),
  dockerUsername := Some("haas"),
  // this fixes stupid idea of adding registry in publishLocal 
  dockerAlias := DockerAlias(registryHost=None,username = dockerUsername.value, name = name.value, tag = Some(version.value))
)

val dockerRegistryDockerHub = Seq(
  dockerUsername := Some("haas")
)

val sharedConfigDocker = Seq(
  maintainer := "Dev0 <dev0@syspulse.io>",
  // openjdk:8-jre-alpine - NOT WORKING ON RP4+ (arm64). Crashes JVM in kubernetes
  // dockerBaseImage := "openjdk:8u212-jre-alpine3.9", //"openjdk:8-jre-alpine",

  // dockerBaseImage := "openjdk:8-jre-alpine",
  // dockerBaseImage := "openjdk:18-slim",
  // dockerBaseImage := "openjdk-s3fs:11-slim",  // WARNING: this image is needed for JavaScript Nashorn !
  // dockerBaseImage := "openjdk:21-slim",
  // dockerBaseImage := "syspulse/openjdk-s3fs:11-slim",  // WARNING: this image is needed for JavaScript Nashorn !
  dockerBaseImage := "openjdk-s3fs:21-slim",
  
  // Add S3 mount options
  // Requires running docker: 
  bashScriptExtraDefines += """/mount-s3.sh""",
  // bashScriptExtraDefines += """ls -l /mnt/s3/""",
  
  dockerUpdateLatest := true,
  dockerUsername := Some("syspulse"),
  dockerExposedVolumes := Seq(s"${appDockerRoot}/logs",s"${appDockerRoot}/conf",s"${appDockerRoot}/data","/data"),
  //dockerRepository := "docker.io",
  dockerExposedPorts := Seq(8080),

  Docker / defaultLinuxInstallLocation := appDockerRoot,

  // Docker / daemonUserUid := None,
  // Docker / daemonUser := "daemon"

  // Experiments with S3 mount compatibility
  Docker / daemonUserUid := Some("1000"),  
  // Docker / daemonUser := "ubuntu",
  // Docker / daemonGroupGid := Some("1000"),
  // Docker / daemonGroup := "ubuntu",
  
) ++ dockerRegistryLocal

// Spark is not working with openjdk:18-slim (cannot access class sun.nio.ch.DirectBuffer)
// openjdk:8-jre
// Also, Spark has problems with /tmp (java.io.IOException: Failed to create a temp directory (under /tmp) after 10 attempts!)
val sharedConfigDockerSpark = sharedConfigDocker ++ Seq(
  //dockerBaseImage := "openjdk:8-jre-alpine",
  //dockerBaseImage := "openjdk:8-jre-slim",
  dockerBaseImage := "openjdk:11-jre-slim",
  Docker / daemonUser := "root"
)

val sharedConfig = Seq(
    //retrieveManaged := true,  
    organization    := "io.syspulse",
    scalaVersion    := Dependencies.scala,
    name            := "trunk3",
    version         := appVersion,

    scalacOptions ++= Seq("-unchecked", "-deprecation", "-feature", "-language:existentials", "-language:implicitConversions", "-language:higherKinds", "-language:reflectiveCalls", "-language:postfixOps"),
    // javacOptions ++= Seq("-target", "1.8", "-source", "1.8"),
    javacOptions ++= Seq("-target", "11", "-source", "11"),
    scalacOptions += "-release:11",
    
    crossVersion := CrossVersion.binary,
    resolvers ++= Seq(
      Resolver.mavenLocal,
      Opts.resolver.sonatypeSnapshots, 
      Opts.resolver.sonatypeReleases,
      "spray repo"         at "https://repo.spray.io/",
      "sonatype releases"  at "https://oss.sonatype.org/content/repositories/releases/",
      "sonatype snapshots" at "https://oss.sonatype.org/content/repositories/snapshots/",
      "typesafe repo"      at "https://repo.typesafe.com/typesafe/releases/",
      "confluent repo"     at "https://packages.confluent.io/maven/",
      "consensys repo"     at "https://artifacts.consensys.net/public/maven/maven/",
      "consensys teku"     at "https://artifacts.consensys.net/public/teku/maven/",
      "mchv"               at "https://mvn.mchv.eu/repository/mchv/",

      "jitpack"            at "https://jitpack.io"
    ),
    
    // needed to fix error with quill-jasync
    libraryDependencySchemes += "org.scala-lang.modules" %% "scala-java8-compat" % VersionScheme.Always,

    // ----------------------- Bloop specific settings -------------------------------------------
    // Add conf/ directory to classpath for running (NOT packaged in JAR)
    Compile / unmanagedClasspath += Attributed.blank(baseDirectory.value / "conf"),
    Runtime / unmanagedClasspath += Attributed.blank(baseDirectory.value / "conf"),

    // Set working directory to project directory (not workspace root) for Bloop
    run / javaOptions := {
      val base = baseDirectory.value
      Seq(s"-Duser.dir=$base")
    },
    Compile / javaOptions := {
      val base = baseDirectory.value
      Seq(s"-Duser.dir=$base")
    }, 
  )

val sharedConfigAssembly = Seq(
  assembly / assemblyMergeStrategy := {
      case x if x.contains("module-info.class") => MergeStrategy.discard
      case x if x.contains("io.netty.versions.properties") => MergeStrategy.first
      case x if x.contains("slf4j/impl/StaticMarkerBinder.class") => MergeStrategy.first
      case x if x.contains("slf4j/impl/StaticMDCBinder.class") => MergeStrategy.first
      case x if x.contains("slf4j/impl/StaticLoggerBinder.class") => MergeStrategy.first
      case x if x.contains("google/protobuf") => MergeStrategy.first
      case x => {
        val oldStrategy = (assembly / assemblyMergeStrategy).value
        oldStrategy(x)
      }
  },
  assembly / assemblyExcludedJars := {
    val cp = (assembly / fullClasspath).value
    cp filter { f =>
      f.data.getName.contains("snakeyaml-1.27-android.jar") || 
      f.data.getName.contains("activation-1.1.1") ||
      f.data.getName.contains("jakarta.activation-api-1.2.1") ||
      f.data.getName.contains("jakarta.activation-2.0.1") 
      //|| f.data.getName == "spark-core_2.11-2.0.1.jar"
    }
  },
  
  assembly / test := {}
)

val sharedConfigAssemblySpark = Seq(
  assembly / assemblyMergeStrategy := {
      case x if x.contains("module-info.class") => MergeStrategy.discard
      case x if x.contains("io.netty.versions.properties") => MergeStrategy.first
      case x if x.contains("slf4j/impl/StaticMarkerBinder.class") => MergeStrategy.first
      case x if x.contains("slf4j/impl/StaticMDCBinder.class") => MergeStrategy.first
      case x if x.contains("slf4j/impl/StaticLoggerBinder.class") => MergeStrategy.first
      case x if x.contains("google/protobuf") => MergeStrategy.first
      case x if x.contains("org/apache/spark/unused/UnusedStubClass.class") => MergeStrategy.first
      case x if x.contains("git.properties") => MergeStrategy.discard
      case x if x.contains("mozilla/public-suffix-list.txt") => MergeStrategy.first
      case x => {
        val oldStrategy = (assembly / assemblyMergeStrategy).value
        oldStrategy(x)
      }
  },
  assembly / assemblyExcludedJars := {
    val cp = (assembly / fullClasspath).value
    cp filter { f =>
      f.data.getName.contains("snakeyaml-1.27-android.jar") || 
      f.data.getName.contains("jakarta.activation-api-1.2.1") ||
      f.data.getName.contains("jakarta.activation-api-1.1.1") ||
      f.data.getName.contains("jakarta.activation-2.0.1.jar") ||
      f.data.getName.contains("jakarta.annotation-api-1.3.5.jar") ||
      f.data.getName.contains("jakarta.ws.rs-api-2.1.6.jar") ||
      f.data.getName.contains("commons-logging-1.1.3.ja") ||
      f.data.getName.contains("aws-java-sdk-bundle-1.11.563.jar") ||
      f.data.getName.contains("jcl-over-slf4j-1.7.30.jar") ||
      (f.data.getName.contains("netty") && (f.data.getName.contains("4.1.50.Final.jar") || (f.data.getName.contains("netty-all-4.1.68.Final.jar"))))

      //|| f.data.getName == "spark-core_2.11-2.0.1.jar"
    }
  },
  
  assembly / test := {}
)

def appDockerConfig(appName:String,appMainClass:String) = 
  Seq(
    name := appName,

    run / mainClass := Some(appMainClass),
    assembly / mainClass := Some(appMainClass),
    Compile / mainClass := Some(appMainClass), // <-- This is very important for DockerPlugin generated stage1 script!
    assembly / assemblyJarName := jarPrefix + appName + "-" + "assembly" + "-"+  appVersion + ".jar",

    Universal / mappings += file(baseDirectory.value.getAbsolutePath+"/conf/application.conf") -> "conf/application.conf",
    Universal / mappings += file(baseDirectory.value.getAbsolutePath+"/conf/logback.xml") -> "conf/logback.xml",
    bashScriptExtraDefines += s"""addJava "-Dconfig.file=${appDockerRoot}/conf/application.conf"""",
    bashScriptExtraDefines += s"""addJava "-Dlogback.configurationFile=${appDockerRoot}/conf/logback.xml"""",   
  )

def appAssemblyConfig(appName:String,appMainClass:String) = 
  Seq(
    name := appName,
    run / mainClass := Some(appMainClass),
    assembly / mainClass := Some(appMainClass),
    Compile / mainClass := Some(appMainClass),
    assembly / assemblyJarName := jarPrefix + appName + "-" + "assembly" + "-"+  appVersion + ".jar",
  )

// ======================================================================================= Modules ==============================

lazy val root = (project in file("."))
  .aggregate(
    trunk_core,
    trunk_pipe,
    trunk_eth,
    // trunk_icp,
    // trunk_vechain,``
    // trunk_stellar,
    // trunk_stark,
    trunk_intercept,
    trunk_ingest,
    trunk_bitcoin,
    trunk_solana,
  )
  .dependsOn(
    trunk_core,
    trunk_pipe,
    trunk_eth,
    // trunk_icp,
    // trunk_vechain,
    // trunk_stellar,
    // trunk_stark,
    trunk_intercept,
    trunk_ingest,
    trunk_bitcoin,
    trunk_solana,
  )
  .disablePlugins(sbtassembly.AssemblyPlugin) // this is needed to prevent generating useless assembly and merge error
  .settings(
    
    sharedConfig,
    sharedConfigDocker,
    dockerBuildxSettings
  )

lazy val trunk_core = (project in file("trunk-core"))
  .disablePlugins(sbtassembly.AssemblyPlugin)  
  .settings (
      sharedConfig,
      name := "trunk-core",
      libraryDependencies ++= 
        Seq(
          libSkelCore,          
          libUUID, 
          libScalaTest % "test"
        ),
    )

lazy val trunk_pipe = (project in file("trunk-pipe"))
  .dependsOn(trunk_core)
  .disablePlugins(sbtassembly.AssemblyPlugin)  
  .settings (
      sharedConfig,
      name := "trunk-pipe",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          libSkelIngest,
          libSkelDSL,
          libSkelBlockchainCore,

          libUUID, 
          libScalaTest % "test"
        ),
    )

lazy val trunk_eth = (project in file("trunk-eth"))
  .dependsOn(trunk_core, trunk_pipe)
  .disablePlugins(sbtassembly.AssemblyPlugin)
  .settings (
      sharedConfig,
      name := "trunk-eth",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          // libSkelSerde,
          libSkelBlockchainEvm,
          libSkelBlockchainTron,
          libSkelIngest,          

          libCsv,
          libUUID,           
          libRequests, // can be replaced with akka-http

          libScalaTest % "test"
        ),
    )

lazy val trunk_icp = (project in file("trunk-icp"))
  .dependsOn(trunk_core, trunk_pipe)
  .disablePlugins(sbtassembly.AssemblyPlugin)
  .settings (
      sharedConfig,
      name := "trunk-icp",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          libSkelIngest,          

          libCsv,
          libUUID,           
          libRequests, // can be replaced with akka-http

          libScalaTest % "test"
        ),
    )

lazy val trunk_vechain = (project in file("trunk-vechain"))
  .dependsOn(trunk_core, trunk_pipe)
  .disablePlugins(sbtassembly.AssemblyPlugin)
  .settings (
      sharedConfig,
      name := "trunk-vechain",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          libSkelIngest,
          libSkelBlockchainEvm,       

          libCsv,
          libUUID,           
          libRequests, // can be replaced with akka-http

          libScalaTest % "test"
        ),
    )

lazy val trunk_stark = (project in file("trunk-stark"))
  .dependsOn(trunk_core, trunk_pipe)
  .disablePlugins(sbtassembly.AssemblyPlugin)
  .settings (
      sharedConfig,
      name := "trunk-stark",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          libSkelIngest,
          libSkelBlockchainEvm,       

          libCsv,
          libUUID,           
          libRequests, // can be replaced with akka-http

          libScalaTest % "test"
        ),
    )

lazy val trunk_stellar = (project in file("trunk-stellar"))
  .dependsOn(trunk_core, trunk_pipe)
  .disablePlugins(sbtassembly.AssemblyPlugin)
  .settings (
      sharedConfig,
      name := "trunk-stellar",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          libSkelIngest,

          libStellar,

          libCsv,
          libUUID,           
          libRequests, // can be replaced with akka-http

          libScalaTest % "test"
        ),
    )

lazy val trunk_solana = (project in file("trunk-solana"))
  .dependsOn(trunk_core, trunk_pipe)
  .disablePlugins(sbtassembly.AssemblyPlugin)
  .settings (
      sharedConfig,
      name := "trunk-solana",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          libSkelIngest,
          
          libCsv,
          libUUID,           
          libRequests, // can be replaced with akka-http

          libScalaTest % "test"
        ),
    )

lazy val trunk_intercept = (project in file("trunk-intercept"))
  .dependsOn(
    trunk_core,
    trunk_pipe,
  )
  .disablePlugins(sbtassembly.AssemblyPlugin)
  //.enablePlugins(JavaAppPackaging)
  .settings (
      sharedConfig,
      // sharedConfigAssembly,
      // sharedConfigDocker,
      // dockerBuildxSettings,
      // appDockerConfig("trunk3","io.haas.intercept.App"),
      
      name := "trunk-intercept",
    
      libraryDependencies ++= 
        Seq(
          libNashorn,
          
          libSkelCore,
          libSkelAuthCore,
          //libSkelDSL,
          
          libScalaTest % "test"
        ),
    )

lazy val trunk_ingest = (project in file("trunk-ingest"))
  .dependsOn(
    trunk_core,
    trunk_pipe,
    trunk_eth,
    trunk_icp,
    trunk_vechain,
    trunk_stark,
    trunk_stellar,
    trunk_solana,
    trunk_bitcoin,

    trunk_intercept
  )
  .enablePlugins(JavaAppPackaging)
  .enablePlugins(DockerPlugin)
  .enablePlugins(AshScriptPlugin)
  .settings (
    sharedConfig,
    sharedConfigAssembly,
    sharedConfigDocker,
    dockerBuildxSettings,

    appDockerConfig("trunk3","io.haas.ingest.App"),
    
    libraryDependencies ++= libHttp ++ libAkka ++ libAlpakka ++ libPrometheus ++ Seq(
      libSkelCore,
      libSkelIngest,      
      libSkelDSL,
      // libSkelNotify,
      libUpickleLib,

      // libCsv,
      // libSkelSerde,

      libSkelCrypto,
      libEthAbi,      

      libRequests, // can be replaced with akka-http

      libScalaTest % "test"
    ),
     
  )

lazy val trunk_stat = (project in file("trunk-stat"))
  .dependsOn(
    trunk_core,
    trunk_pipe,
    trunk_eth,
  )
  .enablePlugins(JavaAppPackaging)
  .settings (
    sharedConfig,
    sharedConfigAssembly,
    sharedConfigDocker,
    dockerBuildxSettings,

    appDockerConfig("trunk-stat","io.haas.stat.App"),
    
    libraryDependencies ++= 
      Seq(
        libSkelCore,         
        libSkelOdometer,
        libScalaTest % "test"
      ),
     
  )

lazy val trunk_bitcoin = (project in file("trunk-bitcoin"))
  .dependsOn(trunk_core, trunk_pipe)
  .disablePlugins(sbtassembly.AssemblyPlugin)
  .settings (
      sharedConfig,
      name := "trunk-bitcoin",
      libraryDependencies ++= 
        Seq(
          libSkelCore,
          libSkelIngest,
          
          libAkkaHttpSpray,
          libScalaTest % "test"
        ),
    )

