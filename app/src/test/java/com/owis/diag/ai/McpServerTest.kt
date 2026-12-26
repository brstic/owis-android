package com.owis.diag.ai

import org.json.JSONArray
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/** The MCP / HTTP protocol of the AI server, over real sockets (no phone, no car: the app is "not open"). */
class McpServerTest {
    companion object {
        private const val PORT = 18484
        private const val TOKEN = "testtoken123"
        private lateinit var server: McpServer
        @BeforeClass @JvmStatic fun up() {
            val tools = OwisTools({ null }, { AiAccess.Full }, java.io.File(System.getProperty("java.io.tmpdir")), "test")
            server = McpServer(tools, PORT, { TOKEN }, "test"); assertTrue(server.start())
        }
        @AfterClass @JvmStatic fun down() = server.stop()
    }

    private class Resp(val code: Int, val body: String, val headers: Map<String, List<String>>)
    private fun http(method: String, path: String, body: String? = null, token: String? = TOKEN): Resp {
        val c = URL("http://127.0.0.1:$PORT$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        c.setRequestProperty("Accept", "application/json, text/event-stream")
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
        val code = c.responseCode
        val text = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        return Resp(code, text, c.headerFields.filterKeys { it != null })
    }
    private fun rpc(method: String, params: JSONObject = JSONObject(), id: Int = 1): JSONObject {
        val r = http("POST", "/mcp", JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params).toString())
        assertEquals(200, r.code); return JSONObject(r.body)
    }

    @Test fun refusesWithoutToken() {
        assertEquals(401, http("POST", "/mcp", "{}", token = null).code)
        assertEquals(401, http("POST", "/mcp", "{}", token = "wrong").code)
        assertEquals(401, http("GET", "/tools", token = null).code)
        assertEquals(200, http("GET", "/tools?token=$TOKEN", token = null).code)
        assertEquals(200, http("GET", "/", token = null).code)                 // help needs no token
    }

    @Test fun initialize() {
        val r = http("POST", "/mcp", """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26","capabilities":{},"clientInfo":{"name":"t","version":"1"}}}""")
        assertEquals(200, r.code)
        val res = JSONObject(r.body).getJSONObject("result")
        assertEquals("2025-03-26", res.getString("protocolVersion"))
        assertEquals("owis", res.getJSONObject("serverInfo").getString("name"))
        assertTrue(res.getJSONObject("capabilities").has("tools"))
        assertTrue(res.getString("instructions").contains("REAL CAR"))
        assertNotNull(r.headers["Mcp-Session-Id"])
        // an unknown version gets the newest one
        val r2 = rpc("initialize", JSONObject().put("protocolVersion", "1999-01-01"))
        assertEquals(McpServer.VERSIONS.first(), r2.getJSONObject("result").getString("protocolVersion"))
    }

    @Test fun notificationGets202() {
        assertEquals(202, http("POST", "/mcp", """{"jsonrpc":"2.0","method":"notifications/initialized"}""").code)
    }

    @Test fun listsTools() {
        val tools = rpc("tools/list").getJSONObject("result").getJSONArray("tools")
        val names = (0 until tools.length()).map { tools.getJSONObject(it).getString("name") }
        for (n in listOf("status", "connect", "full_scan", "read_unit", "clear_faults", "list_functions", "read_values", "sample_live",
                "run_function", "pdk_diagnose", "pdk_learned_data", "pdk_live", "pdk_clutch_pressure", "pdk_teach_in", "pdk_valve_test", "pdk_backup", "list_service_jobs", "run_service_job", "get_log", "owis_guide", "import_vehicle_data"))
            assertTrue("missing $n", n in names)
        val run = (0 until tools.length()).map { tools.getJSONObject(it) }.first { it.getString("name") == "run_function" }
        assertEquals("object", run.getJSONObject("inputSchema").getString("type"))
        assertTrue(run.getJSONObject("annotations").getBoolean("destructiveHint"))
        assertEquals(JSONArray(listOf("unit", "function")).toString(), run.getJSONObject("inputSchema").getJSONArray("required").toString())
    }

    @Test fun callsTools() {
        val st = rpc("tools/call", JSONObject().put("name", "status").put("arguments", JSONObject())).getJSONObject("result")
        assertFalse(st.getBoolean("isError"))
        assertEquals(false, st.getJSONObject("structuredContent").getBoolean("app_open"))
        val g = rpc("tools/call", JSONObject().put("name", "owis_guide")).getJSONObject("result")
        assertTrue(g.getJSONArray("content").getJSONObject(0).getString("text").contains("Not in OWIS"))
        // the app is not open: a car tool says so, as a tool error (not a protocol error)
        val scan = rpc("tools/call", JSONObject().put("name", "full_scan")).getJSONObject("result")
        assertTrue(scan.getBoolean("isError"))
        assertTrue(scan.getJSONArray("content").getJSONObject(0).getString("text").contains("not open"))
        val bad = rpc("tools/call", JSONObject().put("name", "nope"))
        assertEquals(-32602, bad.getJSONObject("error").getInt("code"))
    }

    @Test fun resourcesAndPrompts() {
        assertEquals("owis://guide", rpc("resources/list").getJSONObject("result").getJSONArray("resources").getJSONObject(0).getString("uri"))
        assertTrue(rpc("resources/read", JSONObject().put("uri", "owis://guide")).getJSONObject("result").getJSONArray("contents")
            .getJSONObject(0).getString("text").startsWith("# OWIS"))
        val p = rpc("prompts/get", JSONObject().put("name", "diagnose").put("arguments", JSONObject().put("complaint", "rough idle")))
        assertTrue(p.getJSONObject("result").getJSONArray("messages").getJSONObject(0).getJSONObject("content").getString("text").contains("rough idle"))
        assertEquals(-32601, rpc("no/such").getJSONObject("error").getInt("code"))
    }

    @Test fun batch() {
        val r = http("POST", "/mcp", """[{"jsonrpc":"2.0","id":1,"method":"ping"},{"jsonrpc":"2.0","method":"notifications/initialized"},{"jsonrpc":"2.0","id":2,"method":"tools/list"}]""")
        assertEquals(2, JSONArray(r.body).length())
    }

    @Test fun plainHttp() {
        val t = JSONObject(http("GET", "/tools").body).getJSONArray("tools"); assertTrue(t.length() > 20)
        val s = JSONObject(http("POST", "/call/status", "{}").body); assertTrue(s.getBoolean("ok"))
        assertEquals(404, http("POST", "/call/nope", "{}").code)
        val api = JSONObject(http("GET", "/openapi.json").body)
        assertEquals("3.1.0", api.getString("openapi")); assertTrue(api.getJSONObject("paths").has("/call/run_function"))
        assertTrue(http("GET", "/guide").body.contains("Not in OWIS"))
    }

    @Test fun keepAliveAndChunked() {
        // two requests on one connection, the second one chunked
        java.net.Socket("127.0.0.1", PORT).use { s ->
            val o = s.getOutputStream(); val i = s.getInputStream().bufferedReader()
            val b1 = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""
            o.write("POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer $TOKEN\r\nContent-Type: application/json\r\nContent-Length: ${b1.length}\r\n\r\n$b1".toByteArray())
            val b2 = """{"jsonrpc":"2.0","id":2,"method":"ping"}"""
            o.write(("POST /mcp HTTP/1.1\r\nHost: x\r\nAuthorization: Bearer $TOKEN\r\nTransfer-Encoding: chunked\r\n\r\n" +
                Integer.toHexString(b2.length) + "\r\n" + b2 + "\r\n0\r\n\r\n").toByteArray()); o.flush()
            s.soTimeout = 3000
            val sb = StringBuilder(); val buf = CharArray(4096)
            while (Regex("HTTP/1.1 200").findAll(sb).count() < 2 || !sb.endsWith("}")) { val n = i.read(buf); if (n < 0) break; sb.append(buf, 0, n) }
            assertEquals(2, Regex("HTTP/1.1 200").findAll(sb).count())
            assertTrue(sb.contains("\"id\":2"))
        }
    }
}
