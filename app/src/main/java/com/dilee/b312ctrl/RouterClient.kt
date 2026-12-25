package com.dilee.b312ctrl

import android.util.Base64
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom

class RouterException(val code: Int, message: String) : Exception(message)

/**
 * Huawei HiLink local API client (B312 family).
 * Session: homepage csrf_token meta tags, else api/webserver/token, else SesTokInfo.
 * Tokens are one-time; refreshed from __RequestVerificationToken(one/two) headers.
 * Login: legacy user/login (base64 type 0 / SHA256 type 4) with SCRAM
 * challenge_login fallback for newer firmware (extern_password_type=1).
 */
class RouterClient(private val host: String) {
    private var cookie: String? = null
    private val tokens = ArrayDeque<String>()
    var loggedIn = false
        private set

    private fun base() = "http://$host"

    private data class Resp(val body: String, val headers: Map<String, List<String>>)

    private fun request(method: String, path: String, xmlBody: String? = null, useToken: Boolean = true): Resp {
        val conn = URL(base() + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 6000
        conn.readTimeout = 10000
        conn.instanceFollowRedirects = false
        cookie?.let { conn.setRequestProperty("Cookie", it) }
        if (useToken && tokens.isNotEmpty()) {
            val t = if (tokens.size > 1) tokens.removeFirst() else tokens.first()
            conn.setRequestProperty("__RequestVerificationToken", t)
        }
        if (xmlBody != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/xml")
            conn.outputStream.use { it.write(xmlBody.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..399) conn.inputStream else conn.errorStream
        val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() } ?: ""
        val headers = conn.headerFields.filterKeys { it != null }
        // session cookie
        headers.entries.firstOrNull { it.key.equals("Set-Cookie", true) }?.value?.forEach { sc ->
            val pair = sc.substringBefore(";")
            if (pair.contains("SessionID", true)) cookie = pair
        }
        // refreshed tokens
        fun hdr(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
        val one = hdr("__RequestVerificationTokenone")
        val two = hdr("__RequestVerificationTokentwo")
        if (one != null) { tokens.addLast(one); if (two != null) tokens.addLast(two) }
        else hdr("__RequestVerificationToken")?.let { if (it.isNotBlank()) tokens.addLast(it) }
        if (code >= 400) throw RouterException(code, "HTTP $code")
        return Resp(body, headers)
    }

    private fun checkError(body: String): String {
        val err = Regex("<error>(.*?)</error>", RegexOption.DOT_MATCHES_ALL).find(body)
        if (err != null) {
            val code = tag(err.groupValues[1], "code")?.toIntOrNull() ?: -1
            val msg = tag(err.groupValues[1], "message")?.takeIf { it.isNotBlank() } ?: errorText(code)
            throw RouterException(code, msg)
        }
        return body
    }

    private fun errorText(code: Int) = when (code) {
        100002 -> "මේ router firmware එකේ මේ feature එක support නෑ (100002)"
        100003 -> "Login වෙන්න ඕනේ (100003)"
        100004 -> "Router එක busy, ටිකකින් ආයෙත් try කරන්න (100004)"
        108001 -> "Username එක වැරදියි"
        108002 -> "Password එක වැරදියි"
        108003 -> "දැනටමත් login වෙලා තියෙනවා"
        108006 -> "Username හරි password හරි වැරදියි"
        108007 -> "වැරදි password ගොඩක් ගහලා, ටිකක් ඉඳලා try කරන්න"
        125001, 125002, 125003 -> "Session එක expire වෙලා, ආයෙත් Connect ඔබන්න ($code)"
        else -> "Router error $code"
    }

    fun get(endpoint: String): String = checkError(request("GET", "/api/$endpoint").body)

    fun post(endpoint: String, innerXml: String, refreshCsrf: Boolean = false): String {
        val body = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><request>$innerXml</request>"
        val r = request("POST", "/api/$endpoint", body)
        if (refreshCsrf) {
            // keep only tokens received in this response (already appended); drop stale head ones
            while (tokens.size > 2) tokens.removeFirst()
        }
        return checkError(r.body)
    }

    fun initSession() {
        tokens.clear(); cookie = null; loggedIn = false
        // 1) homepage csrf tokens
        try {
            val home = request("GET", "/", useToken = false).body
            Regex("""name="csrf_token"\s+content="(\S+)"""").findAll(home).forEach { tokens.addLast(it.groupValues[1]) }
            if (tokens.isNotEmpty()) return
        } catch (e: Exception) { /* fall through */ }
        // 2) webserver/token, 3) SesTokInfo
        for ((ep, key) in listOf("webserver/token" to "token", "webserver/SesTokInfo" to "TokInfo")) {
            try {
                val body = checkError(request("GET", "/api/$ep", useToken = false).body)
                tag(body, "SesInfo")?.let { cookie = "SessionID=$it" }
                tag(body, key)?.let { tokens.addLast(it); return }
            } catch (e: Exception) { /* try next */ }
        }
        throw RouterException(-1, "Router එකට connect වෙන්න බෑ. Phone එක router Wi-Fi එකට connect වෙලාද, IP එක හරිද බලන්න.")
    }

    fun login(username: String, password: String) {
        initSession()
        val state = try { get("user/state-login") } catch (e: RouterException) {
            if (e.code == 100002) { loggedIn = true; return } else throw e
        }
        if (tag(state, "State") == "0") { loggedIn = true; return }
        val pwType = tag(state, "password_type")?.toIntOrNull() ?: 0
        val extern = tag(state, "extern_password_type")
        val useScram = if (extern != null) extern == "1" else pwType == 4
        if (useScram && password.isNotEmpty()) {
            try { loginScram(username, password); loggedIn = true; return }
            catch (e: RouterException) {
                if (e.code != 100002 && e.code != 100003) throw e
                if (tokens.isEmpty()) initSession()
            }
        }
        val encoded = when {
            password.isEmpty() -> ""
            pwType == 4 -> {
                val token = tokens.firstOrNull() ?: throw RouterException(-1, "Token එකක් නෑ, ආයෙත් Connect ඔබන්න")
                val inner = Base64.encodeToString(sha256Hex(password).toByteArray(Charsets.US_ASCII), Base64.NO_WRAP)
                Base64.encodeToString(sha256Hex(username + inner + token).toByteArray(Charsets.US_ASCII), Base64.NO_WRAP)
            }
            else -> Base64.encodeToString(password.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
        val resp = post("user/login",
            "<Username>${esc(username)}</Username><Password>$encoded</Password><password_type>$pwType</password_type>",
            refreshCsrf = true)
        if (!resp.contains("OK", true) && tag(resp, "response") == null && resp.isNotBlank() && !resp.contains("<response>"))
            throw RouterException(-1, "Login response එක තේරෙන්නේ නෑ")
        loggedIn = true
    }

    private fun loginScram(username: String, password: String) {
        val rnd = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val firstNonce = rnd.joinToString("") { "%02x".format(it) }
        val challenge = post("user/challenge_login",
            "<username>${esc(username)}</username><firstnonce>$firstNonce</firstnonce><mode>1</mode>",
            refreshCsrf = true)
        val saltHex = tag(challenge, "salt") ?: throw RouterException(100002, "SCRAM support නෑ")
        val iterations = tag(challenge, "iterations")?.toIntOrNull() ?: throw RouterException(100002, "SCRAM support නෑ")
        val serverNonce = tag(challenge, "servernonce") ?: throw RouterException(100002, "SCRAM support නෑ")
        val (proof, serverSig) = scramProof(password, hexToBytes(saltHex), iterations, firstNonce, serverNonce)
        val resp = post("user/authentication_login",
            "<clientproof>$proof</clientproof><finalnonce>$serverNonce</finalnonce>", refreshCsrf = true)
        val returned = tag(resp, "serversignature")
        if (returned == null || !returned.equals(serverSig, true))
            throw RouterException(-1, "Router එකේ login signature එක වැරදියි")
    }

    companion object {
        fun tag(xml: String, name: String): String? =
            Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)?.trim()
                ?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&quot;", "\"")?.replace("&apos;", "'")?.replace("&amp;", "&")

        fun tags(xml: String, name: String): List<String> =
            Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { it.groupValues[1] }.toList()

        fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;").replace("'", "&apos;")

        fun sha256Hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun hexToBytes(hex: String): ByteArray =
            ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

        fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }

        private fun hmac(key: ByteArray, msg: ByteArray): ByteArray {
            val mac = javax.crypto.Mac.getInstance("HmacSHA256")
            mac.init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(msg)
        }

        /** Huawei firmware SCRAM variant: HMAC key/message swapped vs RFC 5802. */
        fun scramProof(password: String, salt: ByteArray, iterations: Int,
                       firstNonce: String, serverNonce: String): Pair<String, String> {
            val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, iterations, 256)
            val salted = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(spec).encoded
            val authMessage = "$firstNonce,$serverNonce,$serverNonce".toByteArray(Charsets.UTF_8)
            val clientKey = hmac("Client Key".toByteArray(Charsets.UTF_8), salted)
            val storedKey = MessageDigest.getInstance("SHA-256").digest(clientKey)
            val clientSig = hmac(authMessage, storedKey)
            val proof = ByteArray(clientKey.size) { (clientKey[it].toInt() xor clientSig[it].toInt()).toByte() }
            val serverKey = hmac("Server Key".toByteArray(Charsets.UTF_8), salted)
            val serverSig = hmac(authMessage, serverKey)
            return proof.toHex() to serverSig.toHex()
        }

        /** LTE band N -> bit 2^(N-1). */
        fun bandMask(bands: Collection<Int>): Long {
            var m = 0L
            for (b in bands) if (b in 1..63) m = m or (1L shl (b - 1))
            return m
        }

        fun maskToBands(mask: Long): List<Int> = (1..63).filter { mask and (1L shl (it - 1)) != 0L }

        fun parseHex(s: String?): Long = s?.trim()?.removePrefix("0x")?.toLongOrNull(16) ?: 0L
    }
}
