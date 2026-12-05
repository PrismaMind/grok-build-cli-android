package ai.grokbuild.phone.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.PipedInputStream
import java.io.PipedOutputStream

class StreamOrderTest {
    @Test
    fun piecesStayInArrivalOrderAndStreamsStaySeparate() {
        val done = joinedStreams(
            listOf(
                false to "out\n",
                true to "err\n",
                false to "out\n",
            ),
        )
        assertEquals("out\nout", done.stdout)
        assertEquals("err", done.stderr)
        assertEquals("out\nerr\nout", done.ordered)
    }

    @Test
    fun readsFromTheTwoPipesKeepTheOrderTheyArrive() {
        val out = PipedOutputStream()
        val err = PipedOutputStream()
        val outIn = PipedInputStream(out)
        val errIn = PipedInputStream(err)
        val writer = Thread {
            out.write("out\n".toByteArray())
            out.flush()
            Thread.sleep(40)
            err.write("err\n".toByteArray())
            err.flush()
            Thread.sleep(40)
            out.write("out\n".toByteArray())
            out.flush()
            Thread.sleep(40)
            out.close()
            err.close()
        }
        writer.start()
        val done = readStreamsInOrder(outIn, errIn)
        writer.join()
        assertEquals("out\nerr\nout", done.ordered)
        assertEquals("out\nout", done.stdout)
        assertEquals("err", done.stderr)
    }

    @Test
    fun orderLogIsTheBodyTheAgentReads() {
        val bytes = record(1, "out\n") + record(2, "err\n") + record(1, "out\n") + byteArrayOf(1, 4, 0, 0)
        val done = parseOrderLog(bytes)
        assertEquals("out\nerr\nout", done?.ordered)
        assertEquals("out\nout", done?.stdout)
        assertEquals("err", done?.stderr)
        assertNull(parseOrderLog(ByteArray(0)))
    }

    @Test
    fun orderArgvLoadsTheLoggerAndSetsTmpdirOnlyForAScriptDirectory() {
        val command = arrayOf("/system/bin/setsid", "/system/bin/sh", "-c", "echo out")
        val script = orderArgv(command, "/data/local/tmp/grok-agent-1").toList()
        assertEquals("/system/bin/env", script[0])
        assertEquals("LD_PRELOAD=$ORDER_LIB_PATH", script[1])
        assertEquals("GROK_ORDER_LOG=$ORDER_LOG_PATH", script[2])
        assertEquals("TMPDIR=/data/local/tmp/grok-agent-1", script[3])
        assertEquals(command.toList(), script.drop(4))
        val commandOnly = orderArgv(command, null).toList()
        assertEquals(false, commandOnly.any { it.startsWith("TMPDIR=") })
        assertEquals(command.toList(), commandOnly.drop(3))
    }

    private fun record(stream: Int, text: String): ByteArray {
        val body = text.toByteArray(Charsets.UTF_8)
        val out = ByteArray(5 + body.size)
        out[0] = stream.toByte()
        val len = body.size
        out[1] = (len and 0xff).toByte()
        out[2] = ((len shr 8) and 0xff).toByte()
        out[3] = ((len shr 16) and 0xff).toByte()
        out[4] = ((len shr 24) and 0xff).toByte()
        body.copyInto(out, 5)
        return out
    }
}