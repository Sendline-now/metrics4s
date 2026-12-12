package metrics4s.it

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.{CompletableFuture, CountDownLatch, TimeUnit}

import org.scalatest.BeforeAndAfterAll
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import cats.effect.IO
import com.mongodb.{ConnectionString, MongoClientSettings}
import com.mongodb.event.{CommandListener, CommandStartedEvent}
import com.mongodb.reactivestreams.client.MongoClients
import org.bson.Document
import org.reactivestreams.{Subscriber, Subscription}
import mongo4s.RsBridgeConfig
import mongo4s.bson.direct.WireCodec
import mongo4s.cats.MongoClientResource
import org.testcontainers.mongodb.MongoDBContainer

import metrics4s.Metrics
import metrics4s.mongo.{CheckOutFailure, Collection, Command, ConnectionState, MongoMetrics}
import metrics4s.testkit.MetricsTestkit

import cats.effect.unsafe.implicits.global
import metrics4s.runtime.cats.CatsInstances.given

final case class User(id: String, name: String) derives WireCodec

final class MongoItSpec extends AnyWordSpec, Matchers, BeforeAndAfterAll:
  private val container = MongoDBContainer("mongo:9.0.9").withReplicaSet()

  given RsBridgeConfig = RsBridgeConfig.default

  override def beforeAll(): Unit = container.start()

  override def afterAll(): Unit = container.stop()

  "the MongoDB listeners on a real server through mongo4s" should {
    "time the commands mongo4s sends and follow its connection pool" in {
      val testkit       = MetricsTestkit()
      given Metrics[IO] = testkit.metrics[IO]
      val defs          = MongoMetrics(List("users"))

      val (found, openDuringUse) = (for
        listeners <- defs.register[IO]
        settings   = listeners.applyTo(MongoClientSettings.builder().applyConnectionString(ConnectionString(container.getReplicaSetUrl()))).build()
        result    <- MongoClientResource.fromSettings[IO](settings).use { client =>
                       for
                         database <- client.getDatabase("it")
                         users    <- database.getDirectCollection[User]("users")
                         _        <- users.insertOne(User("1", "Alice"))
                         _        <- users.insertOne(User("2", "Bob"))
                         found    <- users.find().first
                         open     <- IO(testkit.value(defs.connections, (state = ConnectionState.Open)))
                       yield (found, open)
                     }
      yield result).unsafeRunSync()

      (
        found.map(_.name),
        testkit.histogram(defs.commands, (command = Command.Insert, collection = Collection("users"))).map(_.count),
        testkit.histogram(defs.commands, (command = Command.Find, collection = Collection("users"))).map(_.count),
        openDuringUse.exists(_ >= 1),
        testkit.value(defs.connections, (state = ConnectionState.Open)),
        testkit.value(defs.connections, (state = ConnectionState.CheckedOut)),
        testkit.histogram(defs.checkOut).exists(_.count >= 3),
      ) shouldBe (Some("Alice"), Some(2L), Some(1L), true, Some(0.0), Some(0.0), true)
    }
  }

  "the MongoDB driver" should {
    "count a rejected command and a checkout timeout in a one-connection pool" in {
      val kit           = MetricsTestkit()
      given Metrics[IO] = kit.metrics[IO]
      val defs          = MongoMetrics(List("users"))
      val listeners     = defs.register[IO].unsafeRunSync()
      val entered       = CountDownLatch(1)
      val watch         = AtomicReference[Subscription]()
      val pause         = new CommandListener:
        override def commandStarted(event: CommandStartedEvent): Unit =
          if event.getCommandName == "getMore" then entered.countDown()

      val builder                                              = MongoClientSettings.builder().applyConnectionString(ConnectionString(container.getReplicaSetUrl()))
      builder.applyToConnectionPoolSettings(pool => pool.maxSize(1).maxWaitTime(500, TimeUnit.MILLISECONDS): Unit): Unit
      val client                                               = MongoClients.create(listeners.applyTo(builder).addCommandListener(pause).build())
      def send(command: Document): CompletableFuture[Document] =
        val result = CompletableFuture[Document]()
        client
          .getDatabase("it")
          .runCommand(command)
          .subscribe(new Subscriber[Document]:
            def onSubscribe(subscription: Subscription): Unit = subscription.request(1)
            def onNext(value: Document): Unit                 = result.complete(value): Unit
            def onError(error: Throwable): Unit               = result.completeExceptionally(error): Unit
            def onComplete(): Unit                            = ())
        result
      try
        val malformed = Document("find", "users").append("limit", "invalid")
        intercept[java.util.concurrent.ExecutionException](send(malformed).get(10, TimeUnit.SECONDS))
        kit.value(defs.failures, (command = Command.Find, collection = Collection("users"))) shouldBe Some(1.0)
        client
          .getDatabase("it")
          .watch()
          .maxAwaitTime(4, TimeUnit.SECONDS)
          .subscribe(
            new Subscriber[com.mongodb.client.model.changestream.ChangeStreamDocument[Document]]:
              def onSubscribe(subscription: Subscription): Unit                                             =
                watch.set(subscription)
                subscription.request(1)
              def onNext(value: com.mongodb.client.model.changestream.ChangeStreamDocument[Document]): Unit = ()
              def onError(error: Throwable): Unit                                                           = ()
              def onComplete(): Unit                                                                        = ()
          )
        entered.await(5, TimeUnit.SECONDS) shouldBe true
        intercept[java.util.concurrent.ExecutionException](send(Document("ping", 1)).get(5, TimeUnit.SECONDS))
        kit.value(defs.checkOutFailures, (reason = CheckOutFailure.Timeout)) shouldBe Some(1.0)
      finally
        Option(watch.get()).foreach(_.cancel())
        client.close()
    }
  }
