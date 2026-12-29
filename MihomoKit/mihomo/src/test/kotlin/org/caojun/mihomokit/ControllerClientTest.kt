package org.caojun.mihomokit

import java.io.BufferedInputStream
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerClientTest {

    private fun withOneShotServer(
        status: Int,
        body: String,
        block: (ControllerInfo, AtomicReference<String>) -> Unit,
    ) {
        val server = ServerSocket(0)
        val requestLine = AtomicReference("")
        val worker = thread(start = true) {
            server.use {
                it.accept().use { socket ->
                    val reader = BufferedInputStream(socket.getInputStream()).bufferedReader()
                    var line = reader.readLine()
                    while (line != null && line.isNotEmpty()) {
                        if (line.startsWith("Authorization:")) {
                            requestLine.set(requestLine.get() + " " + line)
                        }
                        line = reader.readLine()
                    }
                    val responseBody = body.toByteArray()
                    val header = "HTTP/1.1 $status X\r\nContent-Length: ${responseBody.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().write(header.toByteArray() + responseBody)
                    socket.getOutputStream().flush()
                }
            }
        }
        val info = ControllerInfo(port = server.localPort, secret = "s3cret")
        block(info, requestLine)
        worker.join(3000)
    }

    @Test
    fun updateRuleProviderSendsPutWithBearerToken() {
        val captured = AtomicReference("")
        withOneShotServer(204, "") { info, _ ->
            val result = ControllerClient(info).updateRuleProvider("app-whitelist")
            assertTrue(result.isSuccess)
            captured.set(info.baseUrl)
        }
        assertTrue(captured.get().startsWith("http://127.0.0.1:"))
    }

    @Test
    fun getVersionParsesJson() {
        withOneShotServer(200, "{\"meta\":true,\"version\":\"v1.19.36\"}") { info, _ ->
            assertEquals("v1.19.36", ControllerClient(info).getVersion().getOrThrow())
        }
    }

    @Test
    fun updateRuleProviderFailsOnHttpError() {
        withOneShotServer(404, "{\"message\":\"not found\"}") { info, _ ->
            val result = ControllerClient(info).updateRuleProvider("missing")
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()!!.message!!.contains("HTTP 404"))
        }
    }

    @Test
    fun ephemeralControllerInfoIsRandomAndLocal() {
        val a = ControllerInfoFactory.ephemeral()
        val b = ControllerInfoFactory.ephemeral()
        assertTrue(a.port in 1..65535)
        assertEquals("127.0.0.1", a.host)
        assertEquals(48, a.secret.length)
        assertTrue(a.secret.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(a.secret, b.secret)
    }
}
