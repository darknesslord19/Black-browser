package app.black.browser

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** DNS-over-HTTPS (RFC 8484) çözümleyici. */
class DohResolver(private val endpoint: String) {
    private class Entry(val addresses: List<InetAddress>, val expires: Long)

    private val cache = ConcurrentHashMap<String, Entry>()

    fun resolve(host: String): List<InetAddress> {
        // IP adresleri ve yerel adlar sisteme bırakılır.
        if (host.contains(':') || host.matches(Regex("[0-9.]+")) || !host.contains('.') || host.endsWith(".local"))
            return InetAddress.getAllByName(host).toList()
        val key = host.lowercase().trimEnd('.')
        cache[key]?.let { if (it.expires > System.currentTimeMillis()) return it.addresses }
        var found = query(key, 1)
        if (found.isEmpty()) found = query(key, 28)
        if (found.isEmpty()) throw java.net.UnknownHostException(host)
        if (cache.size > 2000) cache.clear()
        cache[key] = Entry(found, System.currentTimeMillis() + 5 * 60_000)
        return found
    }

    private fun query(host: String, type: Int): List<InetAddress> {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).apply {
            writeShort(0)       // kimlik
            writeShort(0x0100)  // özyinelemeli sorgu
            writeShort(1)
            writeShort(0); writeShort(0); writeShort(0)
            java.net.IDN.toASCII(host).split('.').forEach { writeByte(it.length); writeBytes(it) }
            writeByte(0)
            writeShort(type)
            writeShort(1)
        }
        // DoH isteği yerel proxy'den geçmemeli.
        val con = URL(endpoint).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        con.connectTimeout = 8000
        con.readTimeout = 8000
        con.requestMethod = "POST"
        con.doOutput = true
        con.setRequestProperty("Content-Type", "application/dns-message")
        con.setRequestProperty("Accept", "application/dns-message")
        con.outputStream.use { it.write(bytes.toByteArray()) }
        if (con.responseCode != 200) throw java.io.IOException("DNS sunucusu HTTP ${con.responseCode}")
        return parse(con.inputStream.use { it.readBytes() })
    }

    private fun parse(data: ByteArray): List<InetAddress> {
        val input = DataInputStream(data.inputStream())
        input.readUnsignedShort()
        val flags = input.readUnsignedShort()
        val questions = input.readUnsignedShort()
        val answers = input.readUnsignedShort()
        input.readInt()
        if (flags and 0x000F != 0) return emptyList()
        fun skipName() {
            while (true) {
                val n = input.readUnsignedByte()
                if (n == 0) return
                if (n and 0xC0 == 0xC0) { input.readUnsignedByte(); return }
                input.readFully(ByteArray(n))
            }
        }
        repeat(questions) { skipName(); input.readInt() }
        val out = mutableListOf<InetAddress>()
        repeat(answers) {
            skipName()
            val type = input.readUnsignedShort()
            input.readUnsignedShort()
            input.readInt()
            val record = ByteArray(input.readUnsignedShort())
            input.readFully(record)
            if ((type == 1 && record.size == 4) || (type == 28 && record.size == 16)) out.add(InetAddress.getByAddress(record))
        }
        return out
    }
}

/**
 * Yalnızca bu cihazdan erişilen (127.0.0.1) küçük HTTP proxy'si. Adları [resolver] ile çözer.
 * HTTPS bağlantıları açılmadan tünellenir; içerik uçtan uca şifreli kalır.
 */
class DnsProxy {
    @Volatile var resolver: DohResolver? = null
    private val pool = Executors.newCachedThreadPool()
    private var server: ServerSocket? = null

    @Synchronized
    fun start(): Int {
        server?.let { return it.localPort }
        val s = ServerSocket(0, 100, InetAddress.getByName("127.0.0.1"))
        server = s
        pool.execute {
            while (!s.isClosed) {
                try {
                    val client = s.accept()
                    pool.execute { serve(client) }
                } catch (_: Exception) { }
            }
        }
        return s.localPort
    }

    private fun readHead(input: InputStream): String? {
        val out = ByteArrayOutputStream()
        var last = 0
        while (out.size() < 65536) {
            val b = input.read()
            if (b < 0) return null
            out.write(b)
            last = (last shl 8) or b
            if (last == 0x0D0A0D0A) return out.toString("ISO-8859-1")
        }
        return null
    }

    private fun connect(host: String, port: Int): Socket {
        val dns = resolver ?: throw java.io.IOException("DNS kapalı")
        var failure: Exception = java.net.UnknownHostException(host)
        for (address in dns.resolve(host).take(4)) {
            val socket = Socket(Proxy.NO_PROXY)
            try {
                socket.connect(InetSocketAddress(address, port), 10000)
                return socket
            } catch (e: Exception) {
                failure = e
                socket.close()
            }
        }
        throw failure
    }

    private fun serve(client: Socket) {
        var remote: Socket? = null
        try {
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val head = readHead(input) ?: return
            val lines = head.trimEnd().split("\r\n")
            val first = lines[0].split(' ')
            if (first.size < 3) return
            try {
                if (first[0] == "CONNECT") {
                    val host = first[1].substringBeforeLast(':').removePrefix("[").removeSuffix("]")
                    remote = connect(host, first[1].substringAfterLast(':').toInt())
                    output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
                    output.flush()
                } else {
                    val uri = URI(first[1].replace(" ", "%20").replace("|", "%7C"))
                    remote = connect(uri.host.removePrefix("[").removeSuffix("]"), if (uri.port > 0) uri.port else 80)
                    val path = (uri.rawPath.ifEmpty { "/" }) + (uri.rawQuery?.let { "?$it" } ?: "")
                    val upgrade = lines.any { it.startsWith("Upgrade:", true) }
                    val headers = lines.drop(1).filter {
                        !it.startsWith("Proxy-", true) && (upgrade || !it.startsWith("Connection:", true))
                    }
                    // Her bağlantı tek isteğe hizmet eder; sonraki istek başka sunucuya gidebilir.
                    val rewritten = "${first[0]} $path ${first[2]}\r\n" + headers.joinToString("") { "$it\r\n" } +
                        (if (upgrade) "" else "Connection: close\r\n") + "\r\n"
                    remote.getOutputStream().write(rewritten.toByteArray(Charsets.ISO_8859_1))
                }
            } catch (e: Exception) {
                output.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                output.flush()
                return
            }
            val target = remote!!
            val upload = pool.submit { pipe(input, target.getOutputStream(), target) }
            pipe(target.getInputStream(), output, client)
            // Yanıt bitti: iki taraf kapatılınca yükleme iş parçacığı da sonlanır.
            target.close()
            client.close()
            upload.get()
        } catch (_: Exception) {
        } finally {
            try { client.close() } catch (_: Exception) { }
            try { remote?.close() } catch (_: Exception) { }
        }
    }

    private fun pipe(from: InputStream, to: OutputStream, destination: Socket) {
        try {
            val buffer = ByteArray(16384)
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
                to.flush()
            }
            destination.shutdownOutput()
        } catch (_: Exception) { }
    }
}
