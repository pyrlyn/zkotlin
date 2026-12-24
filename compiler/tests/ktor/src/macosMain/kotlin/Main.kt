// Ktor client/server roundtrip: CIO server with two routes, CIO client calls them and checks the bodies.
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import io.ktor.client.engine.cio.CIO as ClientCIO

fun main() = runBlocking {
    val port = 18080
    val server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
        routing {
            get("/hello") { call.respondText("Hello, Ktor") }
            get("/json/{n}") {
                val n = call.parameters["n"]!!.toInt()
                call.respondText("{\"n\":$n,\"square\":${n * n}}", ContentType.Application.Json)
            }
        }
    }.start(wait = false)
    val client = HttpClient(ClientCIO)
    try {
        val a = client.get("http://127.0.0.1:$port/hello").bodyAsText()
        val b = client.get("http://127.0.0.1:$port/json/12").bodyAsText()
        check(a == "Hello, Ktor") { "hello: $a" }
        check(b == "{\"n\":12,\"square\":144}") { "json: $b" }
        println("OK $a $b")
    } finally {
        client.close()
        server.stop(100, 500)
    }
}
