package app.nasanywhere

import android.os.SystemClock
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.EnumSet
import java.util.concurrent.TimeUnit

data class Entry(val name: String, val isDir: Boolean, val size: Long, val modified: Long)

/** SMB 2/3 access to the NAS. Every call blocks; use it from one worker thread. */
class Nas(private val host: String, private val user: String, private val password: String) {
    private val client = SMBClient(
        SmbConfig.builder().withTimeout(15, TimeUnit.SECONDS).withSoTimeout(60, TimeUnit.SECONDS).build()
    )
    private var connection: Connection? = null
    private var session: Session? = null
    private val shares = HashMap<String, DiskShare>()

    private fun session(): Session {
        session?.let { if (connection?.isConnected == true) return it }
        reset()
        val c = client.connect(host)
        connection = c
        val auth = if (user.isBlank()) AuthenticationContext.guest()
        else AuthenticationContext(user, password.toCharArray(), "")
        return c.authenticate(auth).also { session = it }
    }

    private fun reset() {
        shares.clear()
        session = null
        try { connection?.close(true) } catch (_: Exception) {}
        connection = null
    }

    fun close() { reset(); client.close() }

    private fun share(name: String): DiskShare {
        val s = session()
        shares[name]?.let { if (it.isConnected) return it }
        val opened = s.connectShare(name) as? DiskShare ?: throw IOException("$name is not a file share")
        shares[name] = opened
        return opened
    }

    private var lastUsed = 0L

    /**
     * Phones sleep and change networks, which kills connections without closing them, so
     * isConnected can't be trusted. Idle connections are replaced, and any failure that isn't
     * an answer from the NAS reconnects and tries once more. Only for work that is safe to repeat.
     */
    fun <T> retrying(block: () -> T): T {
        if (SystemClock.elapsedRealtime() - lastUsed > IDLE_MS) reset()
        val result = try { block() } catch (e: Exception) {
            if (generateSequence<Throwable>(e) { it.cause }.take(10).any { it is SMBApiException }) throw e
            reset()
            block()
        }
        lastUsed = SystemClock.elapsedRealtime()
        return result
    }

    fun listShares(): List<Entry> =
        ServerService(SMBTransportFactories.SRVSVC.getTransport(session())).shares1
            .filter { (it.type and 0xFFFF) == 0 && !it.netName.endsWith("$") }
            .map { Entry(it.netName, true, 0, 0) }
            .sortedBy { it.name.lowercase() }

    fun list(shareName: String, path: String): List<Entry> =
        share(shareName).list(path)
            .filter { it.fileName != "." && it.fileName != ".." }
            .map {
                Entry(
                    it.fileName,
                    it.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value != 0L,
                    it.endOfFile, it.lastWriteTime.toEpochMillis()
                )
            }
            .sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))

    /** Round trip to the NAS, so a dead connection shows up now. */
    fun check(shareName: String) { share(shareName).folderExists("") }

    fun mkdir(shareName: String, path: String) = share(shareName).mkdir(path)

    fun download(shareName: String, path: String, out: OutputStream, progress: (Long) -> Unit) {
        share(shareName).openFile(
            path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN, null
        ).use { f -> f.inputStream.use { pump(it, out, progress) } }
    }

    /** Never overwrites: a name that is taken becomes "name (1).ext". Returns the name used. */
    fun upload(shareName: String, dir: String, name: String, input: InputStream, progress: (Long) -> Unit): String {
        val s = share(shareName)
        val stem = name.substringBeforeLast('.', name)
        val ext = name.removePrefix(stem)
        var used = name
        var n = 1
        while (s.fileExistsOrFolder(join(dir, used))) used = "$stem (${n++})$ext"
        val path = join(dir, used)
        val file = s.openFile(
            path, EnumSet.of(AccessMask.GENERIC_WRITE), null, EnumSet.noneOf(SMB2ShareAccess::class.java),
            SMB2CreateDisposition.FILE_CREATE, null
        )
        try {
            file.use { f -> f.outputStream.use { pump(input, it, progress) } }
        } catch (e: Exception) {
            // Only removes the partial file this call created.
            try { s.rm(path) } catch (_: Exception) {}
            throw e
        }
        return used
    }

    private fun DiskShare.fileExistsOrFolder(path: String) =
        try { fileExists(path) } catch (_: SMBApiException) { folderExists(path) }

    private fun pump(input: InputStream, out: OutputStream, progress: (Long) -> Unit) {
        val buf = ByteArray(256 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
            progress(total)
        }
    }

    companion object {
        private const val IDLE_MS = 30_000L

        fun join(dir: String, name: String) = if (dir.isEmpty()) name else "$dir\\$name"
    }
}
