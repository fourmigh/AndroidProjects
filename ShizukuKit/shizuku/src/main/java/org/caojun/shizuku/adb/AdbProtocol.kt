package org.caojun.shizuku.adb

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ADB 协议常量与报文编解码（客户端侧最小实现）。
 *
 * 参考 https://android.googlesource.com/platform/packages/modules/adb/+/refs/heads/main/protocol.txt
 * 与 Shizuku 的 `AdbMessage` / `AdbProtocol`（Apache-2.0）。
 */
internal object AdbProtocol {

    const val A_SYNC = 0x434e5953
    const val A_CNXN = 0x4e584e43
    const val A_AUTH = 0x48545541
    const val A_OPEN = 0x4e45504f
    const val A_OKAY = 0x59414b4f
    const val A_CLSE = 0x45534c43
    const val A_WRTE = 0x45545257
    const val A_STLS = 0x534c5453

    const val A_VERSION = 0x01000000
    const val A_MAXDATA = 4096

    const val A_STLS_VERSION = 0x01000000

    const val ADB_AUTH_TOKEN = 1
    const val ADB_AUTH_SIGNATURE = 2
    const val ADB_AUTH_RSAPUBLICKEY = 3

    const val HEADER_LENGTH = 24

    /** 一条 ADB 报文。 */
    class Message(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val dataLength: Int,
        val dataCheck: Int,
        val magic: Int,
        val data: ByteArray?,
    ) {

        fun validate() {
            if (command != magic.inv()) {
                throw IOException("invalid adb message: command=0x${command.toString(16)} magic=0x${magic.toString(16)}")
            }
            if (dataLength < 0) {
                throw IOException("invalid adb message: dataLength=$dataLength")
            }
        }

        fun dataText(): String = data?.toString(Charsets.UTF_8)?.trimEnd('\u0000').orEmpty()

        fun toStringShort(): String =
            "cmd=0x${command.toString(16)} arg0=$arg0 arg1=$arg1 len=$dataLength"
    }

    fun connectMessage(): ByteArray = encodeString(A_CNXN, A_VERSION, A_MAXDATA, "host::")

    fun stlsMessage(): ByteArray = encodeBytes(A_STLS, A_STLS_VERSION, 0, null)

    fun authMessage(type: Int, data: ByteArray): ByteArray = encodeBytes(A_AUTH, type, 0, data)

    fun openMessage(localId: Int, destination: String): ByteArray =
        encodeString(A_OPEN, localId, 0, destination)

    fun okayMessage(localId: Int, remoteId: Int): ByteArray =
        encodeBytes(A_OKAY, localId, remoteId, null)

    fun closeMessage(localId: Int, remoteId: Int): ByteArray =
        encodeBytes(A_CLSE, localId, remoteId, null)

    private fun encodeString(command: Int, arg0: Int, arg1: Int, data: String): ByteArray =
        encodeBytes(command, arg0, arg1, data.toByteArray(Charsets.UTF_8) + 0.toByte())

    private fun encodeBytes(command: Int, arg0: Int, arg1: Int, data: ByteArray?): ByteArray {
        val length = data?.size ?: 0
        val buffer = ByteBuffer.allocate(HEADER_LENGTH + length).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(command)
        buffer.putInt(arg0)
        buffer.putInt(arg1)
        buffer.putInt(length)
        buffer.putInt(checksum(data))
        buffer.putInt(command.inv())
        if (data != null) buffer.put(data)
        return buffer.array()
    }

    fun readMessage(input: InputStream): Message {
        val header = ByteArray(HEADER_LENGTH)
        readFully(input, header)

        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val dataLength = buffer.int
        val dataCheck = buffer.int
        val magic = buffer.int

        if (command != magic.inv()) {
            throw IOException("invalid adb header: command=0x${command.toString(16)} magic=0x${magic.toString(16)}")
        }
        if (dataLength < 0 || dataLength > MAX_ACCEPTED_PAYLOAD) {
            throw IOException("invalid adb header: dataLength=$dataLength")
        }

        val data = if (dataLength > 0) ByteArray(dataLength).also { readFully(input, it) } else null
        return Message(command, arg0, arg1, dataLength, dataCheck, magic, data)
    }

    private fun readFully(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read < 0) throw EOFException("adb stream closed")
            offset += read
        }
    }

    private fun checksum(data: ByteArray?): Int {
        if (data == null) return 0
        var sum = 0
        for (b in data) sum += b.toInt() and 0xFF
        return sum
    }

    /** adbd 单条报文不会超过 1 MB（MAX_PAYLOAD_V3），这里留一点余量做防御。 */
    private const val MAX_ACCEPTED_PAYLOAD = 1024 * 1024 + 64
}
