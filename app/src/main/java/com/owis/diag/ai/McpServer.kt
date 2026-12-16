package com.owis.diag.ai

import android.util.Log
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.Executors

/**
 * A small HTTP server on the phone that lets an AI on the same network use OWIS.
 *
 *  - POST /mcp            Model Context Protocol (Streamable HTTP transport, JSON responses, JSON-RPC 2.0)
 *  - GET  /tools          the tools with their JSON schemas (for AIs and scripts without MCP)
 *  - POST /call/<tool>    call one tool with a JSON object of arguments, get its result as JSON
 *  - GET  /openapi.json   the same tools as an OpenAPI 3.1 description (function calling, local models)
 *  - GET  /guide          what OWIS can and cannot do (the same guide the MCP client gets), as Markdown
 *  - GET  /               a short help text
 *
 * Every request needs the pairing token: "Authorization: Bearer <token>" (or ?token=<token> for clients that
 * cannot set headers). Without it the server answers 401 and does nothing.
 */
class McpServer(private val tools: OwisTools, private val port: Int, private val token: () -> String, private val version: String) {
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "owis-mcp").apply { isDaemon = true } }
    @Volatile var running = false; private set
    /** The last requests (shown on the AI access sheet). */
    val recent = java.util.Collections.synchronizedList(mutableListOf<String>())

    fun start(): Boolean {
        if (running) return true
        return runCatching {
            val s = ServerSocket(); s.reuseAddress = true; s.bind(InetSocketAddress(port)); server = s; running = true
            Thread({ acceptLoop(s) }, "owis-mcp-accept").apply { isDaemon = true }.start()
            true
        }.getOrElse { Log.w(TAG, "could not start on $port: $it"); false }
    }

    fun stop() {
        running = false
        runCatching { server?.close() }; server = null
    }

    private fun acceptLoop(s: ServerSocket) {
        while (running) {
            val c = try { s.accept() } catch (e: SocketException) { break } catch (e: Exception) { continue }
            pool.execute { runCatching { serve(c) }.onFailure { Log.w(TAG, "client: $it") }; runCatching { c.close() } }
        }
    }

    private class Req(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: ByteArray)

    private fun serve(c: Socket) {
        c.soTimeout = 120_000
        val input = BufferedInputStream(c.getInputStream()); val out = c.getOutputStream()
        while (running) {
            val req = try { readRequest(input) ?: return } catch (e: SocketTimeoutException) { return }
            val keep = !req.headers["connection"].equals("close", true)
            handle(req, out)
            out.flush()
            if (!keep) return
        }
    }

    private fun readLine(i: InputStream): String? {
        val b = ByteArrayOutputStream(); var prev = -1
        while (true) {
            val x = i.read(); if (x < 0) return if (b.size() == 0) null else b.toString(Charsets.ISO_8859_1.name())
            if (x == '\n'.code) { return b.toString(Charsets.ISO_8859_1.name()).trimEnd('\r') }
            b.write(x); prev = x
            if (b.size() > 16_384) throw IllegalStateException("header line too long")
        }
    }

    private fun readRequest(i: InputStream): Req? {
        var line = readLine(i) ?: return null
        while (line.isEmpty()) line = readLine(i) ?: return null
        val parts = line.split(' ')
        if (parts.size < 2) return null
        val headers = HashMap<String, String>()
        while (true) {
            val h = readLine(i) ?: break
            if (h.isEmpty()) break
            val k = h.indexOf(':'); if (k > 0) headers[h.substring(0, k).trim().lowercase()] = h.substring(k + 1).trim()
        }
        val body = when {
            headers["transfer-encoding"]?.contains("chunked", true) == true -> readChunked(i)
            else -> { val n = headers["content-length"]?.toIntOrNull() ?: 0
                if (n > MAX_BODY) throw IllegalStateException("body too large")
                val b = ByteArray(n); var got = 0
                while (got < n) { val r = i.read(b, got, n - got); if (r < 0) break; got += r }
                b }
        }
        val target = parts[1]; val q = target.indexOf('?')
        val path = if (q >= 0) target.substring(0, q) else target
        val query = if (q < 0) emptyMap() else target.substring(q + 1).split('&').mapNotNull { kv ->
            val e = kv.indexOf('='); if (e <= 0) null else java.net.URLDecoder.decode(kv.substring(0, e), "UTF-8") to java.net.URLDecoder.decode(kv.substring(e + 1), "UTF-8")
        }.toMap()
        return Req(parts[0].uppercase(), path, query, headers, body)
    }

    private fun readChunked(i: InputStream): ByteArray {
        val b = ByteArrayOutputStream()
        while (true) {
            val n = (readLine(i) ?: break).substringBefore(';').trim().toIntOrNull(16) ?: break
            if (n == 0) { while ((readLine(i) ?: "").isNotEmpty()) {}; break }
            if (b.size() + n > MAX_BODY) throw IllegalStateException("body too large")
            val chunk = ByteArray(n); var got = 0
            while (got < n) { val r = i.read(chunk, got, n - got); if (r < 0) break; got += r }
            b.write(chunk, 0, got); readLine(i)
        }
        return b.toByteArray()
    }

    private fun send(out: OutputStream, code: Int, type: String, body: String, extra: Map<String, String> = emptyMap()) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) { 200 -> "OK"; 202 -> "Accepted"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"
            404 -> "Not Found"; 405 -> "Method Not Allowed"; else -> "Error" }
        val sb = StringBuilder("HTTP/1.1 $code $reason\r\n")
        if (code != 204) sb.append("Content-Type: $type\r\n")
        sb.append("Content-Length: ${bytes.size}\r\nCache-Control: no-store\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: Authorization, Content-Type, Mcp-Session-Id, MCP-Protocol-Version\r\n")
        sb.append("Access-Control-Expose-Headers: Mcp-Session-Id\r\n")
        extra.forEach { (k, v) -> sb.append("$k: $v\r\n") }
        sb.append("\r\n")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1)); out.write(bytes)
    }
    private fun sendJson(out: OutputStream, code: Int, o: Any, extra: Map<String, String> = emptyMap()) =
        send(out, code, "application/json; charset=utf-8", o.toString(), extra)

    private fun authorized(r: Req): Boolean {
        val t = token(); if (t.isEmpty()) return false
        val h = r.headers["authorization"]?.trim() ?: ""
        val given = when {
            h.startsWith("Bearer ", true) -> h.substring(7).trim()
            r.headers["x-owis-token"] != null -> r.headers["x-owis-token"]!!.trim()
            else -> r.query["token"] ?: ""
        }
        return constantTimeEquals(given, t)
    }
    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var d = 0; for (k in a.indices) d = d or (a[k].code xor b[k].code); return d == 0
    }

    private fun note(s: String) { recent.add(0, java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + s)
        while (recent.size > 30) recent.removeAt(recent.size - 1) }

    private fun handle(r: Req, out: OutputStream) {
        if (r.method == "OPTIONS") return send(out, 204, "", "")
        if (r.method == "GET" && (r.path == "/" || r.path == "/help")) return send(out, 200, "text/plain; charset=utf-8", help())
        if (r.path.startsWith("/.well-known/")) return sendJson(out, 404, JSONObject().put("error", "not found"))
        if (!authorized(r)) return sendJson(out, 401, JSONObject().put("error", "Missing or wrong token. Send the header \"Authorization: Bearer <token>\" with the token shown in OWIS (More → AI access)."))
        when {
            r.path == "/mcp" && r.method == "POST" -> mcp(r, out)
            r.path == "/mcp" && r.method == "GET" -> sendJson(out, 405, JSONObject().put("error", "This server does not stream; use POST"), mapOf("Allow" to "POST"))
            r.path == "/mcp" && r.method == "DELETE" -> send(out, 204, "", "")
            r.path == "/guide" -> send(out, 200, "text/markdown; charset=utf-8", Guide.text)
            r.path == "/tools" && r.method == "GET" -> sendJson(out, 200, JSONObject().put("tools", tools.list()).put("guide", "/guide"))
            r.path == "/openapi.json" -> sendJson(out, 200, openApi(r))
            r.path.startsWith("/call/") && r.method == "POST" -> {
                val name = r.path.removePrefix("/call/")
                val args = runCatching { val t = String(r.body, Charsets.UTF_8).trim(); if (t.isEmpty()) JSONObject() else JSONObject(t) }.getOrNull()
                    ?: return sendJson(out, 400, JSONObject().put("error", "The body must be a JSON object of arguments"))
                note("REST $name")
                val res = runBlocking { tools.call(name, args) }
                sendJson(out, if (res.unknown) 404 else 200, JSONObject().put("ok", !res.isError).put("result", res.json ?: res.text))
            }
            else -> sendJson(out, 404, JSONObject().put("error", "Unknown path. See GET / for help."))
        }
    }

    // ---- MCP -------------------------------------------------------------------------------------------------------
    private fun mcp(r: Req, out: OutputStream) {
        val text = String(r.body, Charsets.UTF_8).trim()
        val parsed: Any = runCatching { if (text.startsWith("[")) JSONArray(text) else JSONObject(text) }.getOrElse {
            return sendJson(out, 400, rpcError(null, -32700, "Parse error"))
        }
        val extra = HashMap<String, String>()
        if (parsed is JSONArray) {
            val res = JSONArray()
            for (k in 0 until parsed.length()) { val o = parsed.optJSONObject(k) ?: continue; rpc(o, extra)?.let { res.put(it) } }
            if (res.length() == 0) send(out, 202, "", "", extra) else sendJson(out, 200, res, extra)
        } else {
            val res = rpc(parsed as JSONObject, extra)
            if (res == null) send(out, 202, "", "", extra) else sendJson(out, 200, res, extra)
        }
    }

    private fun rpcError(id: Any?, code: Int, msg: String) = JSONObject().put("jsonrpc", "2.0").put("id", id ?: JSONObject.NULL)
        .put("error", JSONObject().put("code", code).put("message", msg))
    private fun rpcOk(id: Any?, result: JSONObject) = JSONObject().put("jsonrpc", "2.0").put("id", id).put("result", result)

    /** One JSON-RPC message; null for notifications (they get no answer). */
    private fun rpc(m: JSONObject, extra: MutableMap<String, String>): JSONObject? {
        val method = m.optString("method"); val params = m.optJSONObject("params") ?: JSONObject()
        if (!m.has("id")) return null                                  // notifications/initialized, cancelled, …
        val id = m.get("id")
        return when (method) {
            "initialize" -> {
                val asked = params.optString("protocolVersion")
                val ver = if (asked in VERSIONS) asked else VERSIONS.first()
                extra["Mcp-Session-Id"] = UUID.randomUUID().toString()
                val who = params.optJSONObject("clientInfo")?.optString("name") ?: "client"
                note("MCP connected: $who")
                rpcOk(id, JSONObject().put("protocolVersion", ver)
                    .put("capabilities", JSONObject().put("tools", JSONObject().put("listChanged", false))
                        .put("resources", JSONObject().put("listChanged", false)).put("prompts", JSONObject().put("listChanged", false)))
                    .put("serverInfo", JSONObject().put("name", "owis").put("title", "OWIS Porsche diagnostics").put("version", version))
                    .put("instructions", Guide.instructions))
            }
            "ping" -> rpcOk(id, JSONObject())
            "tools/list" -> rpcOk(id, JSONObject().put("tools", tools.list()))
            "tools/call" -> {
                val name = params.optString("name"); val args = params.optJSONObject("arguments") ?: JSONObject()
                note("MCP $name")
                val res = runBlocking { tools.call(name, args) }
                if (res.unknown) rpcError(id, -32602, "Unknown tool: $name")
                else {
                    val o = JSONObject().put("content", JSONArray().put(JSONObject().put("type", "text").put("text", res.text))).put("isError", res.isError)
                    (res.json as? JSONObject)?.let { o.put("structuredContent", it) }
                    rpcOk(id, o)
                }
            }
            "resources/list" -> rpcOk(id, JSONObject().put("resources", JSONArray()
                .put(JSONObject().put("uri", "owis://guide").put("name", "guide").put("title", "What OWIS can and cannot do")
                    .put("mimeType", "text/markdown"))))
            "resources/templates/list" -> rpcOk(id, JSONObject().put("resourceTemplates", JSONArray()))
            "resources/read" -> {
                if (params.optString("uri") != "owis://guide") rpcError(id, -32002, "Resource not found")
                else rpcOk(id, JSONObject().put("contents", JSONArray().put(JSONObject().put("uri", "owis://guide").put("mimeType", "text/markdown").put("text", Guide.text))))
            }
            "prompts/list" -> rpcOk(id, JSONObject().put("prompts", JSONArray().apply { Guide.prompts.forEach { (n, p) ->
                put(JSONObject().put("name", n).put("title", p.first).put("description", p.first)
                    .put("arguments", JSONArray().put(JSONObject().put("name", "complaint").put("description", "What the driver notices (optional)").put("required", false)))) } }))
            "prompts/get" -> {
                val p = Guide.prompts[params.optString("name")] ?: return rpcError(id, -32602, "Unknown prompt")
                val complaint = params.optJSONObject("arguments")?.optString("complaint").orEmpty()
                rpcOk(id, JSONObject().put("description", p.first).put("messages", JSONArray().put(JSONObject().put("role", "user")
                    .put("content", JSONObject().put("type", "text").put("text", p.second + if (complaint.isNotBlank()) "\n\nWhat the driver notices: $complaint" else "")))))
            }
            "logging/setLevel", "completion/complete" -> rpcOk(id, JSONObject())
            else -> rpcError(id, -32601, "Method not found: $method")
        }
    }

    private fun openApi(r: Req): JSONObject {
        val host = r.headers["host"] ?: "localhost:$port"
        val paths = JSONObject()
        val list = tools.list()
        for (k in 0 until list.length()) {
            val t = list.getJSONObject(k)
            paths.put("/call/" + t.getString("name"), JSONObject().put("post", JSONObject()
                .put("operationId", t.getString("name")).put("summary", t.optString("title")).put("description", t.optString("description"))
                .put("requestBody", JSONObject().put("required", true).put("content", JSONObject().put("application/json", JSONObject().put("schema", t.getJSONObject("inputSchema")))))
                .put("responses", JSONObject().put("200", JSONObject().put("description", "{ok, result}")))))
        }
        return JSONObject().put("openapi", "3.1.0")
            .put("info", JSONObject().put("title", "OWIS Porsche diagnostics").put("version", version).put("description", Guide.instructions))
            .put("servers", JSONArray().put(JSONObject().put("url", "http://$host")))
            .put("components", JSONObject().put("securitySchemes", JSONObject().put("token", JSONObject().put("type", "http").put("scheme", "bearer"))))
            .put("security", JSONArray().put(JSONObject().put("token", JSONArray())))
            .put("paths", paths)
    }

    private fun help() = """OWIS AI access — Porsche diagnostics on this phone, for an AI on the same network.

MCP (Claude Code, Claude Desktop, Cursor, VS Code, LM Studio, any MCP client):
  URL:     http://<this phone>:$port/mcp      (Streamable HTTP)
  Header:  Authorization: Bearer <token from OWIS → More → AI access>

Without MCP (any AI or script that can make HTTP calls):
  GET  /tools            tools with JSON schemas
  POST /call/<tool>      JSON arguments in, JSON result out
  GET  /openapi.json     OpenAPI 3.1 for function calling
  GET  /guide            what OWIS can and cannot do

Every request needs the token (header above, or ?token=…).
"""

    companion object {
        const val TAG = "OWIS-MCP"
        private const val MAX_BODY = 4 * 1024 * 1024
        val VERSIONS = listOf("2025-06-18", "2025-03-26", "2024-11-05")
    }
}
