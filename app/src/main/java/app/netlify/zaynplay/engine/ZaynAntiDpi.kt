package app.netlify.zaynplay.engine

import java.io.FilterOutputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.Socket
import javax.net.SocketFactory

/**
 * (v2.1.81) AntiDPI for the app's own traffic, ByeDPI-style TCP
 * fragmentation: the first bytes of every connection (the TLS
 * ClientHello carrying the SNI, or the HTTP request line/Host) are
 * written in tiny flushed fragments with small gaps, so DPI boxes
 * that match a hostname inside one packet/segment cannot see it
 * whole. Real technique, no VPN: it covers everything riding
 * app.baseClient (providers, player, downloads, posters).
 */
object ZaynAntiDpi {
    @Volatile var enabled: Boolean = false

    val socketFactory: SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = FragmentingSocket()
        override fun createSocket(host: String?, port: Int): Socket =
            FragmentingSocket().apply { connect(java.net.InetSocketAddress(host, port)) }
        override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            FragmentingSocket().apply {
                bind(java.net.InetSocketAddress(localHost, localPort))
                connect(java.net.InetSocketAddress(host, port))
            }
        override fun createSocket(host: InetAddress?, port: Int): Socket =
            FragmentingSocket().apply { connect(java.net.InetSocketAddress(host, port)) }
        override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            FragmentingSocket().apply {
                bind(java.net.InetSocketAddress(localAddress, localPort))
                connect(java.net.InetSocketAddress(address, port))
            }
    }

    private class FragmentingSocket : Socket() {
        @Volatile private var wrapped: OutputStream? = null
        override fun getOutputStream(): OutputStream {
            wrapped?.let { return it }
            val raw = super.getOutputStream()
            val out = FragmentingOutputStream(raw)
            wrapped = out
            return out
        }
    }

    private class FragmentingOutputStream(raw: OutputStream) : FilterOutputStream(raw) {
        private var fragmented = 0
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (!enabled || fragmented >= FIRST_BYTES) {
                out.write(b, off, len)
                return
            }
            var pos = off
            val end = off + len
            while (pos < end && fragmented < FIRST_BYTES) {
                val chunk = minOf(CHUNK, end - pos, FIRST_BYTES - fragmented)
                out.write(b, pos, chunk)
                out.flush()
                fragmented += chunk
                pos += chunk
                if (pos < end) {
                    try { Thread.sleep(GAP_MS) } catch (e: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    try { setTcpNoDelayHint() } catch (t: Throwable) { }
                }
            }
            if (pos < end) out.write(b, pos, end - pos)
        }
        override fun write(b: Int) {
            if (!enabled || fragmented >= FIRST_BYTES) { out.write(b); return }
            out.write(b); out.flush(); fragmented++
        }
        private fun setTcpNoDelayHint() { /* flush+gap already forces separate segments */ }
        companion object {
            private const val FIRST_BYTES = 1024
            private const val CHUNK = 8
            private const val GAP_MS = 2L
        }
    }
}
