@file:Suppress("NAME_SHADOWING")

package uniffi.argon_core

import com.sun.jna.Library
import com.sun.jna.IntegerType
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.Callback
import com.sun.jna.ptr.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.ConcurrentHashMap
import android.os.Build
import androidx.annotation.RequiresApi
import java.util.concurrent.atomic.AtomicBoolean

@Structure.FieldOrder("capacity", "len", "data")
open class RustBuffer : Structure() {
    @JvmField var capacity: Long = 0
    @JvmField var len: Long = 0
    @JvmField var data: Pointer? = null

    class ByValue: RustBuffer(), Structure.ByValue
    class ByReference: RustBuffer(), Structure.ByReference

   internal fun setValue(other: RustBuffer) {
        capacity = other.capacity
        len = other.len
        data = other.data
    }

    companion object {
        internal fun alloc(size: ULong = 0UL) = uniffiRustCall() { status ->
            UniffiLib.ffi_argon_core_rustbuffer_alloc(size.toLong(), status)
        }.also {
            if(it.data == null) {
               throw RuntimeException("RustBuffer.alloc() returned null data pointer (size=${size})")
           }
        }

        internal fun create(capacity: ULong, len: ULong, data: Pointer?): RustBuffer.ByValue {
            var buf = RustBuffer.ByValue()
            buf.capacity = capacity.toLong()
            buf.len = len.toLong()
            buf.data = data
            return buf
        }

        internal fun free(buf: RustBuffer.ByValue) = uniffiRustCall() { status ->
            UniffiLib.ffi_argon_core_rustbuffer_free(buf, status)
        }
    }

    @Suppress("TooGenericExceptionThrown")
    fun asByteBuffer() =
        this.data?.getByteBuffer(0, this.len)?.also {
            it.order(ByteOrder.BIG_ENDIAN)
        }
}

@Structure.FieldOrder("len", "data")
internal open class ForeignBytes : Structure() {
    @JvmField var len: Int = 0
    @JvmField var data: Pointer? = null

    class ByValue : ForeignBytes(), Structure.ByValue
}

internal object FfiConverterByRefBytes : FfiConverter<java.nio.ByteBuffer, ForeignBytes.ByValue> {
    override fun lower(value: java.nio.ByteBuffer): ForeignBytes.ByValue {
        require(value.isDirect) { "UniFFI zero-copy &[u8] requires a direct ByteBuffer. Use ByteBuffer.allocateDirect()." }
        val remaining = value.remaining()
        val fb = ForeignBytes.ByValue()
        fb.len = remaining
        fb.data = if (remaining == 0) null else com.sun.jna.Native.getDirectBufferPointer(value)?.share(value.position().toLong())
        return fb
    }

    override fun lift(value: ForeignBytes.ByValue): java.nio.ByteBuffer =
        error("ByRef bytes cannot be lifted: zero-copy &[u8] only flows foreign->Rust")

    override fun read(buf: java.nio.ByteBuffer): java.nio.ByteBuffer =
        error("ByRef bytes cannot be read from a buffer: zero-copy &[u8] is only supported in argument position, not nested in records/options/etc.")

    override fun write(value: java.nio.ByteBuffer, buf: java.nio.ByteBuffer): Unit =
        error("ByRef bytes cannot be written to a buffer: zero-copy &[u8] is only supported in argument position, not nested in records/options/etc.")

    override fun allocationSize(value: java.nio.ByteBuffer): ULong =
        error("ByRef bytes have no RustBuffer allocation size: zero-copy &[u8] is only supported in argument position, not nested in records/options/etc.")
}
public interface FfiConverter<KotlinType, FfiType> {
    fun lift(value: FfiType): KotlinType

    fun lower(value: KotlinType): FfiType

    fun read(buf: ByteBuffer): KotlinType

    fun allocationSize(value: KotlinType): ULong

    fun write(value: KotlinType, buf: ByteBuffer)

    fun lowerIntoRustBuffer(value: KotlinType): RustBuffer.ByValue {
        val rbuf = RustBuffer.alloc(allocationSize(value))
        try {
            val bbuf = rbuf.data!!.getByteBuffer(0, rbuf.capacity).also {
                it.order(ByteOrder.BIG_ENDIAN)
            }
            write(value, bbuf)
            rbuf.writeField("len", bbuf.position().toLong())
            return rbuf
        } catch (e: Throwable) {
            RustBuffer.free(rbuf)
            throw e
        }
    }

    fun liftFromRustBuffer(rbuf: RustBuffer.ByValue): KotlinType {
        val byteBuf = rbuf.asByteBuffer()!!
        try {
           val item = read(byteBuf)
           if (byteBuf.hasRemaining()) {
               throw RuntimeException("junk remaining in buffer after lifting, something is very wrong!!")
           }
           return item
        } finally {
            RustBuffer.free(rbuf)
        }
    }
}

public interface FfiConverterRustBuffer<KotlinType>: FfiConverter<KotlinType, RustBuffer.ByValue> {
    override fun lift(value: RustBuffer.ByValue) = liftFromRustBuffer(value)
    override fun lower(value: KotlinType) = lowerIntoRustBuffer(value)
}

internal const val UNIFFI_CALL_SUCCESS = 0.toByte()
internal const val UNIFFI_CALL_ERROR = 1.toByte()
internal const val UNIFFI_CALL_UNEXPECTED_ERROR = 2.toByte()

@Structure.FieldOrder("code", "error_buf")
internal open class UniffiRustCallStatus : Structure() {
    @JvmField var code: Byte = 0
    @JvmField var error_buf: RustBuffer.ByValue = RustBuffer.ByValue()

    class ByValue: UniffiRustCallStatus(), Structure.ByValue

    fun isSuccess(): Boolean {
        return code == UNIFFI_CALL_SUCCESS
    }

    fun isError(): Boolean {
        return code == UNIFFI_CALL_ERROR
    }

    fun isPanic(): Boolean {
        return code == UNIFFI_CALL_UNEXPECTED_ERROR
    }

    companion object {
        fun create(code: Byte, errorBuf: RustBuffer.ByValue): UniffiRustCallStatus.ByValue {
            val callStatus = UniffiRustCallStatus.ByValue()
            callStatus.code = code
            callStatus.error_buf = errorBuf
            return callStatus
        }
    }
}

class InternalException(message: String) : kotlin.Exception(message)

interface UniffiRustCallStatusErrorHandler<E> {
    fun lift(error_buf: RustBuffer.ByValue): E;
}

internal object UniffiRustCallStatusBuffer {
    private val size: Int = UniffiRustCallStatus().size()

    private val buffer = object : ThreadLocal<com.sun.jna.Memory>() {
        override fun initialValue() = com.sun.jna.Memory(size.toLong()).also { it.clear() }
    }

    fun get(): Pointer = buffer.get()!!

    fun takeFailure(buffer: Pointer): UniffiRustCallStatus {
        val status = UniffiRustCallStatus()
        status.pointer.write(0, buffer.getByteArray(0, size), 0, size)
        status.read()
        buffer.setByte(0, UNIFFI_CALL_SUCCESS)
        return status
    }
}

private inline fun <U, E: kotlin.Exception> uniffiRustCallWithError(errorHandler: UniffiRustCallStatusErrorHandler<E>, callback: (Pointer) -> U): U {
    val status = UniffiRustCallStatusBuffer.get()
    val return_value = callback(status)
    if (status.getByte(0) != UNIFFI_CALL_SUCCESS) {
        uniffiHandleCallError(errorHandler, UniffiRustCallStatusBuffer.takeFailure(status))
    }
    return return_value
}

private fun<E: kotlin.Exception> uniffiHandleCallError(errorHandler: UniffiRustCallStatusErrorHandler<E>, status: UniffiRustCallStatus): Nothing {
    if (status.isError()) {
        throw errorHandler.lift(status.error_buf)
    } else if (status.isPanic()) {
        if (status.error_buf.len > 0) {
            throw InternalException(FfiConverterString.lift(status.error_buf))
        } else {
            throw InternalException("Rust panic")
        }
    } else {
        throw InternalException("Unknown rust call status: ${status.code}")
    }
}

object UniffiNullRustCallStatusErrorHandler: UniffiRustCallStatusErrorHandler<InternalException> {
    override fun lift(error_buf: RustBuffer.ByValue): InternalException {
        RustBuffer.free(error_buf)
        return InternalException("Unexpected CALL_ERROR")
    }
}

private inline fun <U> uniffiRustCall(callback: (Pointer) -> U): U {
    return uniffiRustCallWithError(UniffiNullRustCallStatusErrorHandler, callback)
}

internal inline fun<T> uniffiTraitInterfaceCall(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Throwable) {
        val err = try { e.stackTraceToString() } catch(_: Throwable) { "" }
        callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
        callStatus.error_buf = FfiConverterString.lower(err)
    }
}

internal inline fun<T, reified E: Throwable> uniffiTraitInterfaceCallWithError(
    callStatus: UniffiRustCallStatus,
    makeCall: () -> T,
    writeReturn: (T) -> Unit,
    lowerError: (E) -> RustBuffer.ByValue
) {
    try {
        writeReturn(makeCall())
    } catch(e: kotlin.Throwable) {
        if (e is E) {
            callStatus.code = UNIFFI_CALL_ERROR
            callStatus.error_buf = lowerError(e)
        } else {
            val err = try { e.stackTraceToString() } catch(_: Throwable) { "" }
            callStatus.code = UNIFFI_CALL_UNEXPECTED_ERROR
            callStatus.error_buf = FfiConverterString.lower(err)
        }
    }
}
private const val UNIFFI_HANDLEMAP_INITIAL = 1.toLong()
private const val UNIFFI_HANDLEMAP_DELTA = 2.toLong()

internal class UniffiHandleMap<T: Any> {
    private val map = ConcurrentHashMap<Long, T>()
    private val counter = java.util.concurrent.atomic.AtomicLong(UNIFFI_HANDLEMAP_INITIAL)

    val size: Int
        get() = map.size

    fun insert(obj: T): Long {
        val handle = counter.getAndAdd(UNIFFI_HANDLEMAP_DELTA)
        map.put(handle, obj)
        return handle
    }

    fun clone(handle: Long): Long {
        val obj = map.get(handle) ?: throw InternalException("UniffiHandleMap.clone: Invalid handle")
        return insert(obj)
    }

    fun get(handle: Long): T {
        return map.get(handle) ?: throw InternalException("UniffiHandleMap.get: Invalid handle")
    }

    fun remove(handle: Long): T {
        return map.remove(handle) ?: throw InternalException("UniffiHandleMap: Invalid handle")
    }
}

@Synchronized
private fun findLibraryName(componentName: String): String {
    val libOverride = System.getProperty("uniffi.component.$componentName.libraryOverride")
    if (libOverride != null) {
        return libOverride
    }
    return "argon_core"
}

internal interface UniffiRustFutureContinuationCallback : com.sun.jna.Callback {
    fun callback(`data`: Long,`pollResult`: Byte,)
}
internal interface UniffiForeignFutureDroppedCallback : com.sun.jna.Callback {
    fun callback(`handle`: Long,)
}
internal interface UniffiCallbackInterfaceFree : com.sun.jna.Callback {
    fun callback(`handle`: Long,)
}
internal interface UniffiCallbackInterfaceClone : com.sun.jna.Callback {
    fun callback(`handle`: Long,)
    : Long
}
@Structure.FieldOrder("handle", "free")
internal open class UniffiForeignFutureDroppedCallbackStruct(
    @JvmField internal var `handle`: Long = 0.toLong(),
    @JvmField internal var `free`: UniffiForeignFutureDroppedCallback? = null,
) : Structure() {
    class UniffiByValue(
        `handle`: Long = 0.toLong(),
        `free`: UniffiForeignFutureDroppedCallback? = null,
    ): UniffiForeignFutureDroppedCallbackStruct(`handle`,`free`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureDroppedCallbackStruct) {
        `handle` = other.`handle`
        `free` = other.`free`
    }

}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultU8(
    @JvmField internal var `returnValue`: Byte = 0.toByte(),
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Byte = 0.toByte(),
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultU8(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultU8) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteU8 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultU8.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultI8(
    @JvmField internal var `returnValue`: Byte = 0.toByte(),
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Byte = 0.toByte(),
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultI8(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultI8) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteI8 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultI8.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultU16(
    @JvmField internal var `returnValue`: Short = 0.toShort(),
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Short = 0.toShort(),
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultU16(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultU16) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteU16 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultU16.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultI16(
    @JvmField internal var `returnValue`: Short = 0.toShort(),
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Short = 0.toShort(),
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultI16(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultI16) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteI16 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultI16.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultU32(
    @JvmField internal var `returnValue`: Int = 0,
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Int = 0,
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultU32(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultU32) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteU32 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultU32.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultI32(
    @JvmField internal var `returnValue`: Int = 0,
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Int = 0,
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultI32(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultI32) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteI32 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultI32.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultU64(
    @JvmField internal var `returnValue`: Long = 0.toLong(),
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Long = 0.toLong(),
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultU64(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultU64) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteU64 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultU64.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultI64(
    @JvmField internal var `returnValue`: Long = 0.toLong(),
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Long = 0.toLong(),
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultI64(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultI64) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteI64 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultI64.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultF32(
    @JvmField internal var `returnValue`: Float = 0.0f,
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Float = 0.0f,
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultF32(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultF32) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteF32 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultF32.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultF64(
    @JvmField internal var `returnValue`: Double = 0.0,
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: Double = 0.0,
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultF64(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultF64) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteF64 : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultF64.UniffiByValue,)
}
@Structure.FieldOrder("returnValue", "callStatus")
internal open class UniffiForeignFutureResultRustBuffer(
    @JvmField internal var `returnValue`: RustBuffer.ByValue = RustBuffer.ByValue(),
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `returnValue`: RustBuffer.ByValue = RustBuffer.ByValue(),
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultRustBuffer(`returnValue`,`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultRustBuffer) {
        `returnValue` = other.`returnValue`
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteRustBuffer : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultRustBuffer.UniffiByValue,)
}
@Structure.FieldOrder("callStatus")
internal open class UniffiForeignFutureResultVoid(
    @JvmField internal var `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
) : Structure() {
    class UniffiByValue(
        `callStatus`: UniffiRustCallStatus.ByValue = UniffiRustCallStatus.ByValue(),
    ): UniffiForeignFutureResultVoid(`callStatus`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiForeignFutureResultVoid) {
        `callStatus` = other.`callStatus`
    }

}
internal interface UniffiForeignFutureCompleteVoid : com.sun.jna.Callback {
    fun callback(`callbackData`: Long,`result`: UniffiForeignFutureResultVoid.UniffiByValue,)
}
internal interface UniffiCallbackInterfaceForeignLlmMethod0 : com.sun.jna.Callback {
    fun callback(`uniffiHandle`: Long,`prompt`: RustBuffer.ByValue,`gbnf`: RustBuffer.ByValue,`maxTokens`: Int,`uniffiOutReturn`: RustBuffer,uniffiCallStatus: UniffiRustCallStatus,)
}
@Structure.FieldOrder("uniffiFree", "uniffiClone", "infer")
internal open class UniffiVTableCallbackInterfaceForeignLlm(
    @JvmField internal var `uniffiFree`: UniffiCallbackInterfaceFree? = null,
    @JvmField internal var `uniffiClone`: UniffiCallbackInterfaceClone? = null,
    @JvmField internal var `infer`: UniffiCallbackInterfaceForeignLlmMethod0? = null,
) : Structure() {
    class UniffiByValue(
        `uniffiFree`: UniffiCallbackInterfaceFree? = null,
        `uniffiClone`: UniffiCallbackInterfaceClone? = null,
        `infer`: UniffiCallbackInterfaceForeignLlmMethod0? = null,
    ): UniffiVTableCallbackInterfaceForeignLlm(`uniffiFree`,`uniffiClone`,`infer`,), Structure.ByValue

   internal fun uniffiSetValue(other: UniffiVTableCallbackInterfaceForeignLlm) {
        `uniffiFree` = other.`uniffiFree`
        `uniffiClone` = other.`uniffiClone`
        `infer` = other.`infer`
    }

}

internal object IntegrityCheckingUniffiLib {
    init {
        Native.register(IntegrityCheckingUniffiLib::class.java, findLibraryName(componentName = "argon_core"))
        uniffiCheckContractApiVersion(this)
        uniffiCheckApiChecksums(this)
    }

    internal fun ensureInitialized() = Unit
    external fun uniffi_argon_core_checksum_method_argoncore_accept_captured_credit(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_active_payment_rail_kind(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_add_contact_with_aliases(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_add_recurring_bill(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_add_recurring_bill_with_display(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_add_user_card(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_analyze_message_with_llm_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_build_external_payment_handoff(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_cancel_pending_tx(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_compute_next_due_at(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_confirm_and_execute_tx(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_confirm_and_handoff_tx(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_confirm_schedule_bill_proposal(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_confirm_transfer(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_core_info(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_create_transfer_proposal(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_create_transfer_proposal_by_contact_id(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_create_transfer_proposal_by_contact_id_idempotent(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_delete_all_models(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_delete_contact(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_delete_recurring_bill(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_delete_user_card(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_dismiss_captured_credit(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_enqueue_captured_credit_review(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_evaluate_deterministic_triggers(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_evaluate_voice_confirmation_phrase_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_execute_voice_or_text_command(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_expire_stale_pending_transfers(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_format_tiyin_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_active_chat_feed(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_executed_receipt(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_gbnf_ru_intent_grammar(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_gbnf_tool_call_grammar(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_monthly_spend_by_category(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_pending_tx(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_rail_mode(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_total_balance_tiyin(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_get_wallet_snapshot(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_handle_chat_card_action(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_ingest_notification(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_ingest_notification_with_title(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_ingest_shared_text(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_inspect_card(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_list_card_transactions(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_list_contacts(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_list_models(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_list_network_events(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_list_recent_transactions(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_list_recurring_bills(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_list_user_cards(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_llm_attach_foreign(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_llm_load(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_llm_stats(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_llm_status(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_llm_unload(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_log_network_event(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_parse_command_tier0_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_prepare_external_handoff(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_propose_command_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_propose_command_with_llm_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_propose_from_command_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_reactivate_unexecuted_chat_items(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_reconcile_incoming_notification(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_record_incoming_transfer(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_record_incoming_transfer_dedup(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_register_biometric_confirmation_pubkey_hex(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_register_confirmation_public_key(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_register_model(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_rephrase_chat_item_ru(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_search_transactions(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_set_default_card(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_set_rail_mode(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_speaker_delete_profile(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_speaker_enroll_add_sample(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_speaker_enroll_finish(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_speaker_profile_info(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_speaker_set_enforce_owner(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_speaker_verify(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_supported_uzbek_banks(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_update_handoff_target_bank(
    ): Int
    external fun uniffi_argon_core_checksum_method_argoncore_wipe_all_data(
    ): Int
    external fun uniffi_argon_core_checksum_constructor_argoncore_new(
    ): Int
    external fun uniffi_argon_core_checksum_method_foreignllm_infer(
    ): Int
    external fun ffi_argon_core_uniffi_contract_version(
    ): Int

}

internal object UniffiLib {

    internal val CLEANER: UniffiCleaner by lazy {
        UniffiCleaner.create()
    }

    init {
        Native.register(UniffiLib::class.java, findLibraryName(componentName = "argon_core"))
        uniffiEnsureInitialized()
        uniffiCallbackInterfaceForeignLlm.register(this)

    }

    internal fun ensureInitialized() = Unit
    external fun uniffi_argon_core_fn_clone_argoncore(`handle`: Long,uniffi_out_err: Pointer, 
    ): Long
    external fun uniffi_argon_core_fn_free_argoncore(`handle`: Long,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_constructor_argoncore_new(`dbPath`: RustBuffer.ByValue,`encryptionKey`: RustBuffer.ByValue,`binsJson`: RustBuffer.ByValue,`notificationsJson`: RustBuffer.ByValue,`limitsJson`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Long
    external fun uniffi_argon_core_fn_method_argoncore_accept_captured_credit(`ptr`: Long,`chatItemId`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_active_payment_rail_kind(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_add_contact_with_aliases(`ptr`: Long,`displayName`: RustBuffer.ByValue,`rawCardPan`: RustBuffer.ByValue,`cardToken`: RustBuffer.ByValue,`aliasesRu`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_add_recurring_bill(`ptr`: Long,`title`: RustBuffer.ByValue,`category`: RustBuffer.ByValue,`recipientToken`: RustBuffer.ByValue,`expectedAmountTiyin`: Long,`dueDayOfMonth`: Int,`nextDueAt`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_add_recurring_bill_with_display(`ptr`: Long,`title`: RustBuffer.ByValue,`category`: RustBuffer.ByValue,`recipientDisplay`: RustBuffer.ByValue,`recipientToken`: RustBuffer.ByValue,`expectedAmountTiyin`: Long,`dueDayOfMonth`: Int,`nextDueAt`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_add_user_card(`ptr`: Long,`rawPanInput`: RustBuffer.ByValue,`initialBalanceTiyin`: Long,`isDefault`: Byte,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_analyze_message_with_llm_ru(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`channel`: RustBuffer.ByValue,`senderLabel`: RustBuffer.ByValue,`messageText`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_build_external_payment_handoff(`ptr`: Long,`rail`: RustBuffer.ByValue,`confirmedTx`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_cancel_pending_tx(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_compute_next_due_at(`ptr`: Long,`dueDayOfMonth`: Int,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): Long
    external fun uniffi_argon_core_fn_method_argoncore_confirm_and_execute_tx(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,`authProof`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_confirm_and_handoff_tx(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,`targetBank`: RustBuffer.ByValue,`authProof`: RustBuffer.ByValue,`nowMs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_confirm_schedule_bill_proposal(`ptr`: Long,`title`: RustBuffer.ByValue,`category`: RustBuffer.ByValue,`recipientDisplay`: RustBuffer.ByValue,`recipientToken`: RustBuffer.ByValue,`expectedAmountTiyin`: Long,`dueDayOfMonth`: Int,`nextDueAt`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_confirm_transfer(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,`targetBank`: RustBuffer.ByValue,`authProof`: RustBuffer.ByValue,`nowMs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_core_info(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_create_transfer_proposal(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`recipientQueryRu`: RustBuffer.ByValue,`amountTiyin`: Long,`rawSourceText`: RustBuffer.ByValue,`origin`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_create_transfer_proposal_by_contact_id(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`contactId`: RustBuffer.ByValue,`amountTiyin`: Long,`rawSourceText`: RustBuffer.ByValue,`origin`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_create_transfer_proposal_by_contact_id_idempotent(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`contactId`: RustBuffer.ByValue,`amountTiyin`: Long,`rawSourceText`: RustBuffer.ByValue,`origin`: RustBuffer.ByValue,`nowTs`: Long,`clientRequestId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_delete_all_models(`ptr`: Long,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_delete_contact(`ptr`: Long,`contactId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_delete_recurring_bill(`ptr`: Long,`billId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_delete_user_card(`ptr`: Long,`cardId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_dismiss_captured_credit(`ptr`: Long,`chatItemId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Byte
    external fun uniffi_argon_core_fn_method_argoncore_enqueue_captured_credit_review(`ptr`: Long,`amountTiyin`: Long,`cardId`: RustBuffer.ByValue,`senderDisplay`: RustBuffer.ByValue,`maskedText`: RustBuffer.ByValue,`dedupKey`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_evaluate_deterministic_triggers(`ptr`: Long,`defaultCardId`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_evaluate_voice_confirmation_phrase_ru(`ptr`: Long,`rawTranscriptRu`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_execute_voice_or_text_command(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`rawCommandRu`: RustBuffer.ByValue,`origin`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_expire_stale_pending_transfers(`ptr`: Long,`nowMs`: Long,uniffi_out_err: Pointer, 
    ): Int
    external fun uniffi_argon_core_fn_method_argoncore_format_tiyin_ru(`ptr`: Long,`amountTiyin`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_active_chat_feed(`ptr`: Long,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_executed_receipt(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_gbnf_ru_intent_grammar(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_gbnf_tool_call_grammar(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_monthly_spend_by_category(`ptr`: Long,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_pending_tx(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_rail_mode(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_get_total_balance_tiyin(`ptr`: Long,uniffi_out_err: Pointer, 
    ): Long
    external fun uniffi_argon_core_fn_method_argoncore_get_wallet_snapshot(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_handle_chat_card_action(`ptr`: Long,`defaultCardId`: RustBuffer.ByValue,`chatItemId`: RustBuffer.ByValue,`action`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_ingest_notification(`ptr`: Long,`sourcePackage`: RustBuffer.ByValue,`rawText`: RustBuffer.ByValue,`timestamp`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_ingest_notification_with_title(`ptr`: Long,`sourcePackage`: RustBuffer.ByValue,`title`: RustBuffer.ByValue,`rawText`: RustBuffer.ByValue,`timestamp`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_ingest_shared_text(`ptr`: Long,`rawText`: RustBuffer.ByValue,`timestamp`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_inspect_card(`ptr`: Long,`rawInput`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_list_card_transactions(`ptr`: Long,`cardId`: RustBuffer.ByValue,`limit`: Int,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_list_contacts(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_list_models(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_list_network_events(`ptr`: Long,`limit`: Int,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_list_recent_transactions(`ptr`: Long,`limit`: Int,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_list_recurring_bills(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_list_user_cards(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_llm_attach_foreign(`ptr`: Long,`backend`: Long,`modelId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_llm_load(`ptr`: Long,`modelPath`: RustBuffer.ByValue,`params`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_llm_stats(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_llm_status(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_llm_unload(`ptr`: Long,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_log_network_event(`ptr`: Long,`host`: RustBuffer.ByValue,`purpose`: RustBuffer.ByValue,`bytes`: Long,`ts`: Long,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_parse_command_tier0_ru(`ptr`: Long,`rawCommandRu`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_prepare_external_handoff(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,`rail`: RustBuffer.ByValue,`authProof`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_propose_command_ru(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`rawCommandRu`: RustBuffer.ByValue,`origin`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_propose_command_with_llm_ru(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`rawCommandRu`: RustBuffer.ByValue,`origin`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_propose_from_command_ru(`ptr`: Long,`sourceCardId`: RustBuffer.ByValue,`rawCommandRu`: RustBuffer.ByValue,`origin`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_reactivate_unexecuted_chat_items(`ptr`: Long,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): Int
    external fun uniffi_argon_core_fn_method_argoncore_reconcile_incoming_notification(`ptr`: Long,`bank`: RustBuffer.ByValue,`amountUzs`: Long,`timestampMs`: Long,`rawHash`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_record_incoming_transfer(`ptr`: Long,`cardId`: RustBuffer.ByValue,`senderDisplay`: RustBuffer.ByValue,`amountTiyin`: Long,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_record_incoming_transfer_dedup(`ptr`: Long,`cardId`: RustBuffer.ByValue,`senderDisplay`: RustBuffer.ByValue,`amountTiyin`: Long,`nowTs`: Long,`rawHash`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_register_biometric_confirmation_pubkey_hex(`ptr`: Long,`pubkeyDerHex`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_register_confirmation_public_key(`ptr`: Long,`publicKeyDer`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_register_model(`ptr`: Long,`kind`: RustBuffer.ByValue,`modelId`: RustBuffer.ByValue,`path`: RustBuffer.ByValue,`sha256`: RustBuffer.ByValue,`sizeBytes`: Long,`license`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_rephrase_chat_item_ru(`ptr`: Long,`chatItemId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_search_transactions(`ptr`: Long,`query`: RustBuffer.ByValue,`cardId`: RustBuffer.ByValue,`limit`: Int,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_set_default_card(`ptr`: Long,`cardId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_set_rail_mode(`ptr`: Long,`mode`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_speaker_delete_profile(`ptr`: Long,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_speaker_enroll_add_sample(`ptr`: Long,`embedding`: RustBuffer.ByValue,`modelId`: RustBuffer.ByValue,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_speaker_enroll_finish(`ptr`: Long,`nowTs`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_speaker_profile_info(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_speaker_set_enforce_owner(`ptr`: Long,`enforce`: Byte,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_method_argoncore_speaker_verify(`ptr`: Long,`embedding`: RustBuffer.ByValue,`modelId`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_supported_uzbek_banks(`ptr`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_update_handoff_target_bank(`ptr`: Long,`pendingTxId`: RustBuffer.ByValue,`targetBank`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun uniffi_argon_core_fn_method_argoncore_wipe_all_data(`ptr`: Long,uniffi_out_err: Pointer, 
    ): Unit
    external fun uniffi_argon_core_fn_init_callback_vtable_foreignllm(`vtable`: UniffiVTableCallbackInterfaceForeignLlm,
    ): Unit
    external fun ffi_argon_core_rustbuffer_alloc(`size`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun ffi_argon_core_rustbuffer_from_bytes(`bytes`: ForeignBytes.ByValue,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun ffi_argon_core_rustbuffer_free(`buf`: RustBuffer.ByValue,uniffi_out_err: Pointer, 
    ): Unit
    external fun ffi_argon_core_rustbuffer_reserve(`buf`: RustBuffer.ByValue,`additional`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun ffi_argon_core_rust_future_poll_u8(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_u8(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_u8(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_u8(`handle`: Long,uniffi_out_err: Pointer, 
    ): Int
    external fun ffi_argon_core_rust_future_poll_i8(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_i8(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_i8(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_i8(`handle`: Long,uniffi_out_err: Pointer, 
    ): Byte
    external fun ffi_argon_core_rust_future_poll_u16(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_u16(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_u16(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_u16(`handle`: Long,uniffi_out_err: Pointer, 
    ): Int
    external fun ffi_argon_core_rust_future_poll_i16(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_i16(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_i16(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_i16(`handle`: Long,uniffi_out_err: Pointer, 
    ): Short
    external fun ffi_argon_core_rust_future_poll_u32(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_u32(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_u32(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_u32(`handle`: Long,uniffi_out_err: Pointer, 
    ): Int
    external fun ffi_argon_core_rust_future_poll_i32(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_i32(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_i32(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_i32(`handle`: Long,uniffi_out_err: Pointer, 
    ): Int
    external fun ffi_argon_core_rust_future_poll_u64(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_u64(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_u64(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_u64(`handle`: Long,uniffi_out_err: Pointer, 
    ): Long
    external fun ffi_argon_core_rust_future_poll_i64(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_i64(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_i64(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_i64(`handle`: Long,uniffi_out_err: Pointer, 
    ): Long
    external fun ffi_argon_core_rust_future_poll_f32(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_f32(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_f32(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_f32(`handle`: Long,uniffi_out_err: Pointer, 
    ): Float
    external fun ffi_argon_core_rust_future_poll_f64(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_f64(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_f64(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_f64(`handle`: Long,uniffi_out_err: Pointer, 
    ): Double
    external fun ffi_argon_core_rust_future_poll_rust_buffer(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_rust_buffer(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_rust_buffer(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_rust_buffer(`handle`: Long,uniffi_out_err: Pointer, 
    ): RustBuffer.ByValue
    external fun ffi_argon_core_rust_future_poll_void(`handle`: Long,`callback`: UniffiRustFutureContinuationCallback,`callbackData`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_cancel_void(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_free_void(`handle`: Long,
    ): Unit
    external fun ffi_argon_core_rust_future_complete_void(`handle`: Long,uniffi_out_err: Pointer, 
    ): Unit

}

private fun uniffiCheckContractApiVersion(lib: IntegrityCheckingUniffiLib) {
    val bindings_contract_version = 33
    val scaffolding_contract_version = lib.ffi_argon_core_uniffi_contract_version()
    if (bindings_contract_version != scaffolding_contract_version) {
        throw RuntimeException("UniFFI contract version mismatch: try cleaning and rebuilding your project")
    }
}
@Suppress("UNUSED_PARAMETER")
private fun uniffiCheckApiChecksums(lib: IntegrityCheckingUniffiLib) {
    if ((lib.uniffi_argon_core_checksum_method_argoncore_accept_captured_credit() and 0xFFFF) != 194) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_active_payment_rail_kind() and 0xFFFF) != 47611) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_add_contact_with_aliases() and 0xFFFF) != 50366) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_add_recurring_bill() and 0xFFFF) != 53026) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_add_recurring_bill_with_display() and 0xFFFF) != 19675) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_add_user_card() and 0xFFFF) != 56209) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_analyze_message_with_llm_ru() and 0xFFFF) != 10956) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_build_external_payment_handoff() and 0xFFFF) != 41948) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_cancel_pending_tx() and 0xFFFF) != 21904) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_compute_next_due_at() and 0xFFFF) != 46890) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_confirm_and_execute_tx() and 0xFFFF) != 23789) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_confirm_and_handoff_tx() and 0xFFFF) != 9226) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_confirm_schedule_bill_proposal() and 0xFFFF) != 43305) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_confirm_transfer() and 0xFFFF) != 58720) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_core_info() and 0xFFFF) != 57518) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_create_transfer_proposal() and 0xFFFF) != 38714) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_create_transfer_proposal_by_contact_id() and 0xFFFF) != 41602) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_create_transfer_proposal_by_contact_id_idempotent() and 0xFFFF) != 58364) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_delete_all_models() and 0xFFFF) != 7139) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_delete_contact() and 0xFFFF) != 7230) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_delete_recurring_bill() and 0xFFFF) != 39539) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_delete_user_card() and 0xFFFF) != 39881) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_dismiss_captured_credit() and 0xFFFF) != 2370) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_enqueue_captured_credit_review() and 0xFFFF) != 19597) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_evaluate_deterministic_triggers() and 0xFFFF) != 46945) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_evaluate_voice_confirmation_phrase_ru() and 0xFFFF) != 47757) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_execute_voice_or_text_command() and 0xFFFF) != 21188) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_expire_stale_pending_transfers() and 0xFFFF) != 19269) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_format_tiyin_ru() and 0xFFFF) != 10825) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_active_chat_feed() and 0xFFFF) != 12181) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_executed_receipt() and 0xFFFF) != 26727) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_gbnf_ru_intent_grammar() and 0xFFFF) != 53876) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_gbnf_tool_call_grammar() and 0xFFFF) != 24825) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_monthly_spend_by_category() and 0xFFFF) != 54195) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_pending_tx() and 0xFFFF) != 53647) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_rail_mode() and 0xFFFF) != 47109) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_total_balance_tiyin() and 0xFFFF) != 6190) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_get_wallet_snapshot() and 0xFFFF) != 45617) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_handle_chat_card_action() and 0xFFFF) != 74) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_ingest_notification() and 0xFFFF) != 31235) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_ingest_notification_with_title() and 0xFFFF) != 30246) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_ingest_shared_text() and 0xFFFF) != 13673) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_inspect_card() and 0xFFFF) != 5098) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_list_card_transactions() and 0xFFFF) != 18733) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_list_contacts() and 0xFFFF) != 24839) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_list_models() and 0xFFFF) != 59192) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_list_network_events() and 0xFFFF) != 30790) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_list_recent_transactions() and 0xFFFF) != 10352) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_list_recurring_bills() and 0xFFFF) != 45098) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_list_user_cards() and 0xFFFF) != 14925) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_llm_attach_foreign() and 0xFFFF) != 4173) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_llm_load() and 0xFFFF) != 25863) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_llm_stats() and 0xFFFF) != 58554) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_llm_status() and 0xFFFF) != 31529) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_llm_unload() and 0xFFFF) != 51615) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_log_network_event() and 0xFFFF) != 54157) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_parse_command_tier0_ru() and 0xFFFF) != 24309) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_prepare_external_handoff() and 0xFFFF) != 63537) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_propose_command_ru() and 0xFFFF) != 2971) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_propose_command_with_llm_ru() and 0xFFFF) != 27241) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_propose_from_command_ru() and 0xFFFF) != 42322) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_reactivate_unexecuted_chat_items() and 0xFFFF) != 29371) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_reconcile_incoming_notification() and 0xFFFF) != 37149) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_record_incoming_transfer() and 0xFFFF) != 64871) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_record_incoming_transfer_dedup() and 0xFFFF) != 50626) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_register_biometric_confirmation_pubkey_hex() and 0xFFFF) != 55323) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_register_confirmation_public_key() and 0xFFFF) != 51501) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_register_model() and 0xFFFF) != 35890) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_rephrase_chat_item_ru() and 0xFFFF) != 45745) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_search_transactions() and 0xFFFF) != 16575) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_set_default_card() and 0xFFFF) != 32924) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_set_rail_mode() and 0xFFFF) != 5365) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_speaker_delete_profile() and 0xFFFF) != 53544) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_speaker_enroll_add_sample() and 0xFFFF) != 46848) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_speaker_enroll_finish() and 0xFFFF) != 32779) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_speaker_profile_info() and 0xFFFF) != 9379) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_speaker_set_enforce_owner() and 0xFFFF) != 22966) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_speaker_verify() and 0xFFFF) != 15697) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_supported_uzbek_banks() and 0xFFFF) != 45983) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_update_handoff_target_bank() and 0xFFFF) != 44764) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_argoncore_wipe_all_data() and 0xFFFF) != 8770) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_constructor_argoncore_new() and 0xFFFF) != 23290) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
    if ((lib.uniffi_argon_core_checksum_method_foreignllm_infer() and 0xFFFF) != 24229) {
        throw RuntimeException("UniFFI API checksum mismatch: try cleaning and rebuilding your project")
    }
}

public fun uniffiEnsureInitialized() {
    IntegrityCheckingUniffiLib.ensureInitialized()
    UniffiLib.ensureInitialized()
}

interface Disposable {
    fun destroy()
    companion object {
        fun destroy(vararg args: Any?) {
            for (arg in args) {
                when (arg) {
                    is Disposable -> arg.destroy()
                    is ArrayList<*> -> {
                        for (idx in arg.indices) {
                            val element = arg[idx]
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Map<*, *> -> {
                        for (element in arg.values) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                    is Iterable<*> -> {
                        for (element in arg) {
                            if (element is Disposable) {
                                element.destroy()
                            }
                        }
                    }
                }
            }
        }
    }
}

inline fun <T : Disposable?, R> T.use(block: (T) -> R) =
    try {
        block(this)
    } finally {
        try {
            this?.destroy()
        } catch (e: Throwable) {
        }
    }

object UniffiWithHandle

object NoHandle
internal const val IDX_CALLBACK_FREE = 0
internal const val UNIFFI_CALLBACK_SUCCESS = 0
internal const val UNIFFI_CALLBACK_ERROR = 1
internal const val UNIFFI_CALLBACK_UNEXPECTED_ERROR = 2

public abstract class FfiConverterCallbackInterface<CallbackInterface: Any>: FfiConverter<CallbackInterface, Long> {
    internal val handleMap = UniffiHandleMap<CallbackInterface>()

    internal fun drop(handle: Long) {
        handleMap.remove(handle)
    }

    override fun lift(value: Long): CallbackInterface {
        return handleMap.get(value)
    }

    override fun read(buf: ByteBuffer) = lift(buf.getLong())

    override fun lower(value: CallbackInterface) = handleMap.insert(value)

    override fun allocationSize(value: CallbackInterface) = 8UL

    override fun write(value: CallbackInterface, buf: ByteBuffer) {
        buf.putLong(lower(value))
    }
}
interface UniffiCleaner {
    interface Cleanable {
        fun clean()
    }

    fun register(value: Any, cleanUpTask: Runnable): UniffiCleaner.Cleanable

    companion object
}

private class UniffiJnaCleaner : UniffiCleaner {
    private val cleaner = com.sun.jna.internal.Cleaner.getCleaner()

    override fun register(value: Any, cleanUpTask: Runnable): UniffiCleaner.Cleanable =
        UniffiJnaCleanable(cleaner.register(value, cleanUpTask))
}

private class UniffiJnaCleanable(
    private val cleanable: com.sun.jna.internal.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

private fun UniffiCleaner.Companion.create(): UniffiCleaner =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        AndroidSystemCleaner()
    } else {
        UniffiJnaCleaner()
    }

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleaner : UniffiCleaner {
    val cleaner = android.system.SystemCleaner.cleaner()

    override fun register(value: Any, cleanUpTask: Runnable): UniffiCleaner.Cleanable =
        AndroidSystemCleanable(cleaner.register(value, cleanUpTask))
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class AndroidSystemCleanable(
    private val cleanable: java.lang.ref.Cleaner.Cleanable,
) : UniffiCleaner.Cleanable {
    override fun clean() = cleanable.clean()
}

public object FfiConverterUInt: FfiConverter<UInt, Int> {
    override fun lift(value: Int): UInt {
        return value.toUInt()
    }

    override fun read(buf: ByteBuffer): UInt {
        return lift(buf.getInt())
    }

    override fun lower(value: UInt): Int {
        return value.toInt()
    }

    override fun allocationSize(value: UInt) = 4UL

    override fun write(value: UInt, buf: ByteBuffer) {
        buf.putInt(value.toInt())
    }
}

public object FfiConverterInt: FfiConverter<Int, Int> {
    override fun lift(value: Int): Int {
        return value
    }

    override fun read(buf: ByteBuffer): Int {
        return buf.getInt()
    }

    override fun lower(value: Int): Int {
        return value
    }

    override fun allocationSize(value: Int) = 4UL

    override fun write(value: Int, buf: ByteBuffer) {
        buf.putInt(value)
    }
}

public object FfiConverterULong: FfiConverter<ULong, Long> {
    override fun lift(value: Long): ULong {
        return value.toULong()
    }

    override fun read(buf: ByteBuffer): ULong {
        return lift(buf.getLong())
    }

    override fun lower(value: ULong): Long {
        return value.toLong()
    }

    override fun allocationSize(value: ULong) = 8UL

    override fun write(value: ULong, buf: ByteBuffer) {
        buf.putLong(value.toLong())
    }
}

public object FfiConverterLong: FfiConverter<Long, Long> {
    override fun lift(value: Long): Long {
        return value
    }

    override fun read(buf: ByteBuffer): Long {
        return buf.getLong()
    }

    override fun lower(value: Long): Long {
        return value
    }

    override fun allocationSize(value: Long) = 8UL

    override fun write(value: Long, buf: ByteBuffer) {
        buf.putLong(value)
    }
}

public object FfiConverterFloat: FfiConverter<Float, Float> {
    override fun lift(value: Float): Float {
        return value
    }

    override fun read(buf: ByteBuffer): Float {
        return buf.getFloat()
    }

    override fun lower(value: Float): Float {
        return value
    }

    override fun allocationSize(value: Float) = 4UL

    override fun write(value: Float, buf: ByteBuffer) {
        buf.putFloat(value)
    }
}

public object FfiConverterDouble: FfiConverter<Double, Double> {
    override fun lift(value: Double): Double {
        return value
    }

    override fun read(buf: ByteBuffer): Double {
        return buf.getDouble()
    }

    override fun lower(value: Double): Double {
        return value
    }

    override fun allocationSize(value: Double) = 8UL

    override fun write(value: Double, buf: ByteBuffer) {
        buf.putDouble(value)
    }
}

public object FfiConverterBoolean: FfiConverter<Boolean, Byte> {
    override fun lift(value: Byte): Boolean {
        return value.toInt() != 0
    }

    override fun read(buf: ByteBuffer): Boolean {
        return lift(buf.get())
    }

    override fun lower(value: Boolean): Byte {
        return if (value) 1.toByte() else 0.toByte()
    }

    override fun allocationSize(value: Boolean) = 1UL

    override fun write(value: Boolean, buf: ByteBuffer) {
        buf.put(lower(value))
    }
}

public object FfiConverterString: FfiConverter<String, RustBuffer.ByValue> {
    override fun lift(value: RustBuffer.ByValue): String {
        try {
            val byteArr = ByteArray(value.len.toInt())
            value.asByteBuffer()!!.get(byteArr)
            return byteArr.toString(Charsets.UTF_8)
        } finally {
            RustBuffer.free(value)
        }
    }

    override fun read(buf: ByteBuffer): String {
        val len = buf.getInt()
        val byteArr = ByteArray(len)
        buf.get(byteArr)
        return byteArr.toString(Charsets.UTF_8)
    }

    fun toUtf8(value: String): ByteBuffer {
        return Charsets.UTF_8.newEncoder().run {
            onMalformedInput(CodingErrorAction.REPORT)
            encode(CharBuffer.wrap(value))
        }
    }

    override fun lower(value: String): RustBuffer.ByValue {
        val byteBuf = toUtf8(value)
        val rbuf = RustBuffer.alloc(byteBuf.limit().toULong())
        rbuf.asByteBuffer()!!.put(byteBuf)
        return rbuf
    }

    override fun allocationSize(value: String): ULong {
        val sizeForLength = 4UL
        val sizeForString = value.length.toULong() * 3UL
        return sizeForLength + sizeForString
    }

    override fun write(value: String, buf: ByteBuffer) {
        val byteBuf = toUtf8(value)
        buf.putInt(byteBuf.limit())
        buf.put(byteBuf)
    }
}

public object FfiConverterByteArray: FfiConverterRustBuffer<ByteArray> {
    override fun read(buf: ByteBuffer): ByteArray {
        val len = buf.getInt()
        val byteArr = ByteArray(len)
        buf.get(byteArr)
        return byteArr
    }
    override fun allocationSize(value: ByteArray): ULong {
        return 4UL + value.size.toULong()
    }
    override fun write(value: ByteArray, buf: ByteBuffer) {
        buf.putInt(value.size)
        buf.put(value)
    }
}

public interface ArgonCoreInterface {

    fun `acceptCapturedCredit`(`chatItemId`: kotlin.String, `nowTs`: kotlin.Long): TransactionReceipt?

    fun `activePaymentRailKind`(): PaymentRailKind

    fun `addContactWithAliases`(`displayName`: kotlin.String, `rawCardPan`: kotlin.String, `cardToken`: kotlin.String, `aliasesRu`: List<kotlin.String>, `nowTs`: kotlin.Long): ContactRecord

    fun `addRecurringBill`(`title`: kotlin.String, `category`: kotlin.String, `recipientToken`: kotlin.String, `expectedAmountTiyin`: kotlin.Long, `dueDayOfMonth`: kotlin.Int, `nextDueAt`: kotlin.Long): RecurringBill

    fun `addRecurringBillWithDisplay`(`title`: kotlin.String, `category`: kotlin.String, `recipientDisplay`: kotlin.String, `recipientToken`: kotlin.String, `expectedAmountTiyin`: kotlin.Long, `dueDayOfMonth`: kotlin.Int, `nextDueAt`: kotlin.Long): RecurringBill

    fun `addUserCard`(`rawPanInput`: kotlin.String, `initialBalanceTiyin`: kotlin.Long, `isDefault`: kotlin.Boolean, `nowTs`: kotlin.Long): Card

    fun `analyzeMessageWithLlmRu`(`sourceCardId`: kotlin.String, `channel`: kotlin.String, `senderLabel`: kotlin.String, `messageText`: kotlin.String, `nowTs`: kotlin.Long): CommandProposal

    fun `buildExternalPaymentHandoff`(`rail`: PaymentRailKind, `confirmedTx`: PendingTransaction): ExternalPaymentHandoffPayload

    fun `cancelPendingTx`(`pendingTxId`: kotlin.String)

    fun `computeNextDueAt`(`dueDayOfMonth`: kotlin.Int, `nowTs`: kotlin.Long): kotlin.Long

    fun `confirmAndExecuteTx`(`pendingTxId`: kotlin.String, `authProof`: AuthProof, `nowTs`: kotlin.Long): TransactionReceipt

    fun `confirmAndHandoffTx`(`pendingTxId`: kotlin.String, `targetBank`: kotlin.String?, `authProof`: AuthProof, `nowMs`: kotlin.Long): HandoffInstruction

    fun `confirmScheduleBillProposal`(`title`: kotlin.String, `category`: kotlin.String, `recipientDisplay`: kotlin.String, `recipientToken`: kotlin.String, `expectedAmountTiyin`: kotlin.Long, `dueDayOfMonth`: kotlin.Int, `nextDueAt`: kotlin.Long): RecurringBill

    fun `confirmTransfer`(`pendingTxId`: kotlin.String, `targetBank`: kotlin.String?, `authProof`: AuthProof, `nowMs`: kotlin.Long): ConfirmTransferOutcome

    fun `coreInfo`(): CoreInfo

    fun `createTransferProposal`(`sourceCardId`: kotlin.String, `recipientQueryRu`: kotlin.String, `amountTiyin`: kotlin.Long, `rawSourceText`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): PendingTransaction

    fun `createTransferProposalByContactId`(`sourceCardId`: kotlin.String, `contactId`: kotlin.String, `amountTiyin`: kotlin.Long, `rawSourceText`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): PendingTransaction

    fun `createTransferProposalByContactIdIdempotent`(`sourceCardId`: kotlin.String, `contactId`: kotlin.String, `amountTiyin`: kotlin.Long, `rawSourceText`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long, `clientRequestId`: kotlin.String): PendingTransaction

    fun `deleteAllModels`()

    fun `deleteContact`(`contactId`: kotlin.String)

    fun `deleteRecurringBill`(`billId`: kotlin.String)

    fun `deleteUserCard`(`cardId`: kotlin.String)

    fun `dismissCapturedCredit`(`chatItemId`: kotlin.String): kotlin.Boolean

    fun `enqueueCapturedCreditReview`(`amountTiyin`: kotlin.Long, `cardId`: kotlin.String, `senderDisplay`: kotlin.String, `maskedText`: kotlin.String, `dedupKey`: kotlin.String, `nowTs`: kotlin.Long): ChatItem?

    fun `evaluateDeterministicTriggers`(`defaultCardId`: kotlin.String, `nowTs`: kotlin.Long): List<ChatItem>

    fun `evaluateVoiceConfirmationPhraseRu`(`rawTranscriptRu`: kotlin.String): VoiceConfirmationDecision

    fun `executeVoiceOrTextCommand`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandExecutionOutcome

    fun `expireStalePendingTransfers`(`nowMs`: kotlin.Long): kotlin.UInt

    fun `formatTiyinRu`(`amountTiyin`: kotlin.Long): kotlin.String

    fun `getActiveChatFeed`(`nowTs`: kotlin.Long): List<ChatItem>

    fun `getExecutedReceipt`(`pendingTxId`: kotlin.String): TransactionReceipt?

    fun `getGbnfRuIntentGrammar`(): kotlin.String

    fun `getGbnfToolCallGrammar`(): kotlin.String

    fun `getMonthlySpendByCategory`(`nowTs`: kotlin.Long): List<CategorySpendSummary>

    fun `getPendingTx`(`pendingTxId`: kotlin.String): PendingTransaction

    fun `getRailMode`(): RailMode

    fun `getTotalBalanceTiyin`(): kotlin.Long

    fun `getWalletSnapshot`(): WalletSnapshot

    fun `handleChatCardAction`(`defaultCardId`: kotlin.String, `chatItemId`: kotlin.String, `action`: ChatCardAction, `nowTs`: kotlin.Long): ChatActionOutcome

    fun `ingestNotification`(`sourcePackage`: kotlin.String, `rawText`: kotlin.String, `timestamp`: kotlin.Long): IngestOutcome

    fun `ingestNotificationWithTitle`(`sourcePackage`: kotlin.String, `title`: kotlin.String?, `rawText`: kotlin.String, `timestamp`: kotlin.Long): IngestOutcome

    fun `ingestSharedText`(`rawText`: kotlin.String, `timestamp`: kotlin.Long): IngestOutcome

    fun `inspectCard`(`rawInput`: kotlin.String): CardInspectionResult

    fun `listCardTransactions`(`cardId`: kotlin.String, `limit`: kotlin.UInt): List<TransactionRecord>

    fun `listContacts`(): List<ContactRecord>

    fun `listModels`(): List<ModelRecord>

    fun `listNetworkEvents`(`limit`: kotlin.UInt): List<NetworkEvent>

    fun `listRecentTransactions`(`limit`: kotlin.UInt): List<TransactionRecord>

    fun `listRecurringBills`(): List<RecurringBill>

    fun `listUserCards`(): List<Card>

    fun `llmAttachForeign`(`backend`: ForeignLlm, `modelId`: kotlin.String)

    fun `llmLoad`(`modelPath`: kotlin.String, `params`: LlmParams): LlmInfo

    fun `llmStats`(): LlmRuntimeStats?

    fun `llmStatus`(): LlmStatus

    fun `llmUnload`()

    fun `logNetworkEvent`(`host`: kotlin.String, `purpose`: kotlin.String, `bytes`: kotlin.Long, `ts`: kotlin.Long)

    fun `parseCommandTier0Ru`(`rawCommandRu`: kotlin.String): ParsedCommandIntent

    fun `prepareExternalHandoff`(`pendingTxId`: kotlin.String, `rail`: PaymentRailKind, `authProof`: AuthProof, `nowTs`: kotlin.Long): ExternalPaymentHandoffPayload

    fun `proposeCommandRu`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandProposal

    fun `proposeCommandWithLlmRu`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandProposal

    fun `proposeFromCommandRu`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandExecutionOutcome

    fun `reactivateUnexecutedChatItems`(`nowTs`: kotlin.Long): kotlin.UInt

    fun `reconcileIncomingNotification`(`bank`: kotlin.String, `amountUzs`: kotlin.Long, `timestampMs`: kotlin.Long, `rawHash`: kotlin.String): ReconcileResult

    fun `recordIncomingTransfer`(`cardId`: kotlin.String, `senderDisplay`: kotlin.String, `amountTiyin`: kotlin.Long, `nowTs`: kotlin.Long): TransactionReceipt

    fun `recordIncomingTransferDedup`(`cardId`: kotlin.String, `senderDisplay`: kotlin.String, `amountTiyin`: kotlin.Long, `nowTs`: kotlin.Long, `rawHash`: kotlin.String): TransactionReceipt?

    fun `registerBiometricConfirmationPubkeyHex`(`pubkeyDerHex`: kotlin.String)

    fun `registerConfirmationPublicKey`(`publicKeyDer`: kotlin.ByteArray)

    fun `registerModel`(`kind`: ModelKind, `modelId`: kotlin.String, `path`: kotlin.String, `sha256`: kotlin.String, `sizeBytes`: kotlin.Long, `license`: kotlin.String, `nowTs`: kotlin.Long): ModelRecord

    fun `rephraseChatItemRu`(`chatItemId`: kotlin.String): kotlin.String

    fun `searchTransactions`(`query`: kotlin.String, `cardId`: kotlin.String?, `limit`: kotlin.UInt): List<TransactionRecord>

    fun `setDefaultCard`(`cardId`: kotlin.String): Card

    fun `setRailMode`(`mode`: RailMode)

    fun `speakerDeleteProfile`()

    fun `speakerEnrollAddSample`(`embedding`: List<kotlin.Float>, `modelId`: kotlin.String, `nowTs`: kotlin.Long): SpeakerEnrollmentState

    fun `speakerEnrollFinish`(`nowTs`: kotlin.Long): SpeakerProfileInfo

    fun `speakerProfileInfo`(): SpeakerProfileInfo?

    fun `speakerSetEnforceOwner`(`enforce`: kotlin.Boolean)

    fun `speakerVerify`(`embedding`: List<kotlin.Float>, `modelId`: kotlin.String): SpeakerDecision

    fun `supportedUzbekBanks`(): List<UzbekBankApp>

    fun `updateHandoffTargetBank`(`pendingTxId`: kotlin.String, `targetBank`: kotlin.String): HandoffInstruction

    fun `wipeAllData`()

    companion object
}

open class ArgonCore: Disposable, AutoCloseable, ArgonCoreInterface
{

    @Suppress("UNUSED_PARAMETER")
    constructor(withHandle: UniffiWithHandle, handle: Long) {
        this.handle = handle
        this.cleanable = UniffiLib.CLEANER.register(this, UniffiCleanAction(handle))
    }

    @Suppress("UNUSED_PARAMETER")
    constructor(noHandle: NoHandle) {
        this.handle = 0
        this.cleanable = null
    }
    constructor(`dbPath`: kotlin.String, `encryptionKey`: kotlin.ByteArray, `binsJson`: kotlin.String, `notificationsJson`: kotlin.String, `limitsJson`: kotlin.String) :
        this(UniffiWithHandle, 
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_constructor_argoncore_new(

        FfiConverterString.lower(`dbPath`),
        FfiConverterByteArray.lower(`encryptionKey`),
        FfiConverterString.lower(`binsJson`),
        FfiConverterString.lower(`notificationsJson`),
        FfiConverterString.lower(`limitsJson`),_status)
}
    )

    protected val handle: Long
    protected val cleanable: UniffiCleaner.Cleanable?

    private val wasDestroyed = AtomicBoolean(false)
    private val callCounter = AtomicLong(1)

    val uniffiIsDestroyed: Boolean get() = wasDestroyed.get()

    override fun destroy() {
        if (this.wasDestroyed.compareAndSet(false, true)) {
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable?.clean()
            }
        }
    }

    @Synchronized
    override fun close() {
        this.destroy()
    }

    internal inline fun <R> callWithHandle(block: (handle: Long) -> R): R {
        do {
            val c = this.callCounter.get()
            if (c == 0L) {
                throw IllegalStateException("${this.javaClass.simpleName} object has already been destroyed")
            }
            if (c == Long.MAX_VALUE) {
                throw IllegalStateException("${this.javaClass.simpleName} call counter would overflow")
            }
        } while (! this.callCounter.compareAndSet(c, c + 1L))
        try {
            return block(this.uniffiCloneHandle())
        } finally {
            if (this.callCounter.decrementAndGet() == 0L) {
                cleanable?.clean()
            }
        }
    }

    private class UniffiCleanAction(private val handle: Long) : Runnable {
        override fun run() {
            if (handle == 0.toLong()) {
                return;
            }
            uniffiRustCall { status ->
                UniffiLib.uniffi_argon_core_fn_free_argoncore(handle, status)
            }
        }
    }

    fun uniffiCloneHandle(): Long {
        if (handle == 0.toLong()) {
            throw InternalException("uniffiCloneHandle() called on NoHandle object");
        }
        return uniffiRustCall() { status ->
            UniffiLib.uniffi_argon_core_fn_clone_argoncore(handle, status).also {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    java.lang.ref.Reference.reachabilityFence(this)
                }
            }
        }
    }

    @Throws(CoreException::class)override fun `acceptCapturedCredit`(`chatItemId`: kotlin.String, `nowTs`: kotlin.Long): TransactionReceipt? {
            return FfiConverterOptionalTypeTransactionReceipt.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_accept_captured_credit(
        it,

        FfiConverterString.lower(`chatItemId`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    override fun `activePaymentRailKind`(): PaymentRailKind {
            return FfiConverterTypePaymentRailKind.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_active_payment_rail_kind(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `addContactWithAliases`(`displayName`: kotlin.String, `rawCardPan`: kotlin.String, `cardToken`: kotlin.String, `aliasesRu`: List<kotlin.String>, `nowTs`: kotlin.Long): ContactRecord {
            return FfiConverterTypeContactRecord.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_add_contact_with_aliases(
        it,

        FfiConverterString.lower(`displayName`),
        FfiConverterString.lower(`rawCardPan`),
        FfiConverterString.lower(`cardToken`),
        FfiConverterSequenceString.lower(`aliasesRu`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `addRecurringBill`(`title`: kotlin.String, `category`: kotlin.String, `recipientToken`: kotlin.String, `expectedAmountTiyin`: kotlin.Long, `dueDayOfMonth`: kotlin.Int, `nextDueAt`: kotlin.Long): RecurringBill {
            return FfiConverterTypeRecurringBill.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_add_recurring_bill(
        it,

        FfiConverterString.lower(`title`),
        FfiConverterString.lower(`category`),
        FfiConverterString.lower(`recipientToken`),
        FfiConverterLong.lower(`expectedAmountTiyin`),
        FfiConverterInt.lower(`dueDayOfMonth`),
        FfiConverterLong.lower(`nextDueAt`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `addRecurringBillWithDisplay`(`title`: kotlin.String, `category`: kotlin.String, `recipientDisplay`: kotlin.String, `recipientToken`: kotlin.String, `expectedAmountTiyin`: kotlin.Long, `dueDayOfMonth`: kotlin.Int, `nextDueAt`: kotlin.Long): RecurringBill {
            return FfiConverterTypeRecurringBill.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_add_recurring_bill_with_display(
        it,

        FfiConverterString.lower(`title`),
        FfiConverterString.lower(`category`),
        FfiConverterString.lower(`recipientDisplay`),
        FfiConverterString.lower(`recipientToken`),
        FfiConverterLong.lower(`expectedAmountTiyin`),
        FfiConverterInt.lower(`dueDayOfMonth`),
        FfiConverterLong.lower(`nextDueAt`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `addUserCard`(`rawPanInput`: kotlin.String, `initialBalanceTiyin`: kotlin.Long, `isDefault`: kotlin.Boolean, `nowTs`: kotlin.Long): Card {
            return FfiConverterTypeCard.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_add_user_card(
        it,

        FfiConverterString.lower(`rawPanInput`),
        FfiConverterLong.lower(`initialBalanceTiyin`),
        FfiConverterBoolean.lower(`isDefault`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `analyzeMessageWithLlmRu`(`sourceCardId`: kotlin.String, `channel`: kotlin.String, `senderLabel`: kotlin.String, `messageText`: kotlin.String, `nowTs`: kotlin.Long): CommandProposal {
            return FfiConverterTypeCommandProposal.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_analyze_message_with_llm_ru(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`channel`),
        FfiConverterString.lower(`senderLabel`),
        FfiConverterString.lower(`messageText`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `buildExternalPaymentHandoff`(`rail`: PaymentRailKind, `confirmedTx`: PendingTransaction): ExternalPaymentHandoffPayload {
            return FfiConverterTypeExternalPaymentHandoffPayload.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_build_external_payment_handoff(
        it,

        FfiConverterTypePaymentRailKind.lower(`rail`),
        FfiConverterTypePendingTransaction.lower(`confirmedTx`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `cancelPendingTx`(`pendingTxId`: kotlin.String)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_cancel_pending_tx(
        it,

        FfiConverterString.lower(`pendingTxId`),_status)
}
    }

    @Throws(CoreException::class)override fun `computeNextDueAt`(`dueDayOfMonth`: kotlin.Int, `nowTs`: kotlin.Long): kotlin.Long {
            return FfiConverterLong.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_compute_next_due_at(
        it,

        FfiConverterInt.lower(`dueDayOfMonth`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `confirmAndExecuteTx`(`pendingTxId`: kotlin.String, `authProof`: AuthProof, `nowTs`: kotlin.Long): TransactionReceipt {
            return FfiConverterTypeTransactionReceipt.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_confirm_and_execute_tx(
        it,

        FfiConverterString.lower(`pendingTxId`),
        FfiConverterTypeAuthProof.lower(`authProof`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `confirmAndHandoffTx`(`pendingTxId`: kotlin.String, `targetBank`: kotlin.String?, `authProof`: AuthProof, `nowMs`: kotlin.Long): HandoffInstruction {
            return FfiConverterTypeHandoffInstruction.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_confirm_and_handoff_tx(
        it,

        FfiConverterString.lower(`pendingTxId`),
        FfiConverterOptionalString.lower(`targetBank`),
        FfiConverterTypeAuthProof.lower(`authProof`),
        FfiConverterLong.lower(`nowMs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `confirmScheduleBillProposal`(`title`: kotlin.String, `category`: kotlin.String, `recipientDisplay`: kotlin.String, `recipientToken`: kotlin.String, `expectedAmountTiyin`: kotlin.Long, `dueDayOfMonth`: kotlin.Int, `nextDueAt`: kotlin.Long): RecurringBill {
            return FfiConverterTypeRecurringBill.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_confirm_schedule_bill_proposal(
        it,

        FfiConverterString.lower(`title`),
        FfiConverterString.lower(`category`),
        FfiConverterString.lower(`recipientDisplay`),
        FfiConverterString.lower(`recipientToken`),
        FfiConverterLong.lower(`expectedAmountTiyin`),
        FfiConverterInt.lower(`dueDayOfMonth`),
        FfiConverterLong.lower(`nextDueAt`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `confirmTransfer`(`pendingTxId`: kotlin.String, `targetBank`: kotlin.String?, `authProof`: AuthProof, `nowMs`: kotlin.Long): ConfirmTransferOutcome {
            return FfiConverterTypeConfirmTransferOutcome.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_confirm_transfer(
        it,

        FfiConverterString.lower(`pendingTxId`),
        FfiConverterOptionalString.lower(`targetBank`),
        FfiConverterTypeAuthProof.lower(`authProof`),
        FfiConverterLong.lower(`nowMs`),_status)
}
    }
    )
    }

    override fun `coreInfo`(): CoreInfo {
            return FfiConverterTypeCoreInfo.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_core_info(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `createTransferProposal`(`sourceCardId`: kotlin.String, `recipientQueryRu`: kotlin.String, `amountTiyin`: kotlin.Long, `rawSourceText`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): PendingTransaction {
            return FfiConverterTypePendingTransaction.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_create_transfer_proposal(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`recipientQueryRu`),
        FfiConverterLong.lower(`amountTiyin`),
        FfiConverterString.lower(`rawSourceText`),
        FfiConverterTypeTxOrigin.lower(`origin`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `createTransferProposalByContactId`(`sourceCardId`: kotlin.String, `contactId`: kotlin.String, `amountTiyin`: kotlin.Long, `rawSourceText`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): PendingTransaction {
            return FfiConverterTypePendingTransaction.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_create_transfer_proposal_by_contact_id(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`contactId`),
        FfiConverterLong.lower(`amountTiyin`),
        FfiConverterString.lower(`rawSourceText`),
        FfiConverterTypeTxOrigin.lower(`origin`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `createTransferProposalByContactIdIdempotent`(`sourceCardId`: kotlin.String, `contactId`: kotlin.String, `amountTiyin`: kotlin.Long, `rawSourceText`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long, `clientRequestId`: kotlin.String): PendingTransaction {
            return FfiConverterTypePendingTransaction.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_create_transfer_proposal_by_contact_id_idempotent(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`contactId`),
        FfiConverterLong.lower(`amountTiyin`),
        FfiConverterString.lower(`rawSourceText`),
        FfiConverterTypeTxOrigin.lower(`origin`),
        FfiConverterLong.lower(`nowTs`),
        FfiConverterString.lower(`clientRequestId`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `deleteAllModels`()
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_delete_all_models(
        it,
        _status)
}
    }

    @Throws(CoreException::class)override fun `deleteContact`(`contactId`: kotlin.String)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_delete_contact(
        it,

        FfiConverterString.lower(`contactId`),_status)
}
    }

    @Throws(CoreException::class)override fun `deleteRecurringBill`(`billId`: kotlin.String)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_delete_recurring_bill(
        it,

        FfiConverterString.lower(`billId`),_status)
}
    }

    @Throws(CoreException::class)override fun `deleteUserCard`(`cardId`: kotlin.String)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_delete_user_card(
        it,

        FfiConverterString.lower(`cardId`),_status)
}
    }

    @Throws(CoreException::class)override fun `dismissCapturedCredit`(`chatItemId`: kotlin.String): kotlin.Boolean {
            return FfiConverterBoolean.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_dismiss_captured_credit(
        it,

        FfiConverterString.lower(`chatItemId`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `enqueueCapturedCreditReview`(`amountTiyin`: kotlin.Long, `cardId`: kotlin.String, `senderDisplay`: kotlin.String, `maskedText`: kotlin.String, `dedupKey`: kotlin.String, `nowTs`: kotlin.Long): ChatItem? {
            return FfiConverterOptionalTypeChatItem.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_enqueue_captured_credit_review(
        it,

        FfiConverterLong.lower(`amountTiyin`),
        FfiConverterString.lower(`cardId`),
        FfiConverterString.lower(`senderDisplay`),
        FfiConverterString.lower(`maskedText`),
        FfiConverterString.lower(`dedupKey`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `evaluateDeterministicTriggers`(`defaultCardId`: kotlin.String, `nowTs`: kotlin.Long): List<ChatItem> {
            return FfiConverterSequenceTypeChatItem.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_evaluate_deterministic_triggers(
        it,

        FfiConverterString.lower(`defaultCardId`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    override fun `evaluateVoiceConfirmationPhraseRu`(`rawTranscriptRu`: kotlin.String): VoiceConfirmationDecision {
            return FfiConverterTypeVoiceConfirmationDecision.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_evaluate_voice_confirmation_phrase_ru(
        it,

        FfiConverterString.lower(`rawTranscriptRu`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `executeVoiceOrTextCommand`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandExecutionOutcome {
            return FfiConverterTypeCommandExecutionOutcome.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_execute_voice_or_text_command(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`rawCommandRu`),
        FfiConverterTypeTxOrigin.lower(`origin`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `expireStalePendingTransfers`(`nowMs`: kotlin.Long): kotlin.UInt {
            return FfiConverterUInt.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_expire_stale_pending_transfers(
        it,

        FfiConverterLong.lower(`nowMs`),_status)
}
    }
    )
    }

    override fun `formatTiyinRu`(`amountTiyin`: kotlin.Long): kotlin.String {
            return FfiConverterString.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_format_tiyin_ru(
        it,

        FfiConverterLong.lower(`amountTiyin`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `getActiveChatFeed`(`nowTs`: kotlin.Long): List<ChatItem> {
            return FfiConverterSequenceTypeChatItem.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_active_chat_feed(
        it,

        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `getExecutedReceipt`(`pendingTxId`: kotlin.String): TransactionReceipt? {
            return FfiConverterOptionalTypeTransactionReceipt.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_executed_receipt(
        it,

        FfiConverterString.lower(`pendingTxId`),_status)
}
    }
    )
    }

    override fun `getGbnfRuIntentGrammar`(): kotlin.String {
            return FfiConverterString.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_gbnf_ru_intent_grammar(
        it,
        _status)
}
    }
    )
    }

    override fun `getGbnfToolCallGrammar`(): kotlin.String {
            return FfiConverterString.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_gbnf_tool_call_grammar(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `getMonthlySpendByCategory`(`nowTs`: kotlin.Long): List<CategorySpendSummary> {
            return FfiConverterSequenceTypeCategorySpendSummary.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_monthly_spend_by_category(
        it,

        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `getPendingTx`(`pendingTxId`: kotlin.String): PendingTransaction {
            return FfiConverterTypePendingTransaction.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_pending_tx(
        it,

        FfiConverterString.lower(`pendingTxId`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `getRailMode`(): RailMode {
            return FfiConverterTypeRailMode.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_rail_mode(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `getTotalBalanceTiyin`(): kotlin.Long {
            return FfiConverterLong.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_total_balance_tiyin(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `getWalletSnapshot`(): WalletSnapshot {
            return FfiConverterTypeWalletSnapshot.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_get_wallet_snapshot(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `handleChatCardAction`(`defaultCardId`: kotlin.String, `chatItemId`: kotlin.String, `action`: ChatCardAction, `nowTs`: kotlin.Long): ChatActionOutcome {
            return FfiConverterTypeChatActionOutcome.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_handle_chat_card_action(
        it,

        FfiConverterString.lower(`defaultCardId`),
        FfiConverterString.lower(`chatItemId`),
        FfiConverterTypeChatCardAction.lower(`action`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `ingestNotification`(`sourcePackage`: kotlin.String, `rawText`: kotlin.String, `timestamp`: kotlin.Long): IngestOutcome {
            return FfiConverterTypeIngestOutcome.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_ingest_notification(
        it,

        FfiConverterString.lower(`sourcePackage`),
        FfiConverterString.lower(`rawText`),
        FfiConverterLong.lower(`timestamp`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `ingestNotificationWithTitle`(`sourcePackage`: kotlin.String, `title`: kotlin.String?, `rawText`: kotlin.String, `timestamp`: kotlin.Long): IngestOutcome {
            return FfiConverterTypeIngestOutcome.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_ingest_notification_with_title(
        it,

        FfiConverterString.lower(`sourcePackage`),
        FfiConverterOptionalString.lower(`title`),
        FfiConverterString.lower(`rawText`),
        FfiConverterLong.lower(`timestamp`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `ingestSharedText`(`rawText`: kotlin.String, `timestamp`: kotlin.Long): IngestOutcome {
            return FfiConverterTypeIngestOutcome.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_ingest_shared_text(
        it,

        FfiConverterString.lower(`rawText`),
        FfiConverterLong.lower(`timestamp`),_status)
}
    }
    )
    }

    override fun `inspectCard`(`rawInput`: kotlin.String): CardInspectionResult {
            return FfiConverterTypeCardInspectionResult.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_inspect_card(
        it,

        FfiConverterString.lower(`rawInput`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `listCardTransactions`(`cardId`: kotlin.String, `limit`: kotlin.UInt): List<TransactionRecord> {
            return FfiConverterSequenceTypeTransactionRecord.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_list_card_transactions(
        it,

        FfiConverterString.lower(`cardId`),
        FfiConverterUInt.lower(`limit`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `listContacts`(): List<ContactRecord> {
            return FfiConverterSequenceTypeContactRecord.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_list_contacts(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `listModels`(): List<ModelRecord> {
            return FfiConverterSequenceTypeModelRecord.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_list_models(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `listNetworkEvents`(`limit`: kotlin.UInt): List<NetworkEvent> {
            return FfiConverterSequenceTypeNetworkEvent.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_list_network_events(
        it,

        FfiConverterUInt.lower(`limit`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `listRecentTransactions`(`limit`: kotlin.UInt): List<TransactionRecord> {
            return FfiConverterSequenceTypeTransactionRecord.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_list_recent_transactions(
        it,

        FfiConverterUInt.lower(`limit`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `listRecurringBills`(): List<RecurringBill> {
            return FfiConverterSequenceTypeRecurringBill.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_list_recurring_bills(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `listUserCards`(): List<Card> {
            return FfiConverterSequenceTypeCard.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_list_user_cards(
        it,
        _status)
}
    }
    )
    }

    override fun `llmAttachForeign`(`backend`: ForeignLlm, `modelId`: kotlin.String)
        = 
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_llm_attach_foreign(
        it,

        FfiConverterTypeForeignLlm.lower(`backend`),
        FfiConverterString.lower(`modelId`),_status)
}
    }

    @Throws(CoreException::class)override fun `llmLoad`(`modelPath`: kotlin.String, `params`: LlmParams): LlmInfo {
            return FfiConverterTypeLlmInfo.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_llm_load(
        it,

        FfiConverterString.lower(`modelPath`),
        FfiConverterTypeLlmParams.lower(`params`),_status)
}
    }
    )
    }

    override fun `llmStats`(): LlmRuntimeStats? {
            return FfiConverterOptionalTypeLlmRuntimeStats.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_llm_stats(
        it,
        _status)
}
    }
    )
    }

    override fun `llmStatus`(): LlmStatus {
            return FfiConverterTypeLlmStatus.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_llm_status(
        it,
        _status)
}
    }
    )
    }

    override fun `llmUnload`()
        = 
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_llm_unload(
        it,
        _status)
}
    }

    @Throws(CoreException::class)override fun `logNetworkEvent`(`host`: kotlin.String, `purpose`: kotlin.String, `bytes`: kotlin.Long, `ts`: kotlin.Long)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_log_network_event(
        it,

        FfiConverterString.lower(`host`),
        FfiConverterString.lower(`purpose`),
        FfiConverterLong.lower(`bytes`),
        FfiConverterLong.lower(`ts`),_status)
}
    }

    @Throws(CoreException::class)override fun `parseCommandTier0Ru`(`rawCommandRu`: kotlin.String): ParsedCommandIntent {
            return FfiConverterTypeParsedCommandIntent.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_parse_command_tier0_ru(
        it,

        FfiConverterString.lower(`rawCommandRu`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `prepareExternalHandoff`(`pendingTxId`: kotlin.String, `rail`: PaymentRailKind, `authProof`: AuthProof, `nowTs`: kotlin.Long): ExternalPaymentHandoffPayload {
            return FfiConverterTypeExternalPaymentHandoffPayload.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_prepare_external_handoff(
        it,

        FfiConverterString.lower(`pendingTxId`),
        FfiConverterTypePaymentRailKind.lower(`rail`),
        FfiConverterTypeAuthProof.lower(`authProof`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `proposeCommandRu`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandProposal {
            return FfiConverterTypeCommandProposal.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_propose_command_ru(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`rawCommandRu`),
        FfiConverterTypeTxOrigin.lower(`origin`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `proposeCommandWithLlmRu`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandProposal {
            return FfiConverterTypeCommandProposal.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_propose_command_with_llm_ru(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`rawCommandRu`),
        FfiConverterTypeTxOrigin.lower(`origin`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `proposeFromCommandRu`(`sourceCardId`: kotlin.String, `rawCommandRu`: kotlin.String, `origin`: TxOrigin, `nowTs`: kotlin.Long): CommandExecutionOutcome {
            return FfiConverterTypeCommandExecutionOutcome.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_propose_from_command_ru(
        it,

        FfiConverterString.lower(`sourceCardId`),
        FfiConverterString.lower(`rawCommandRu`),
        FfiConverterTypeTxOrigin.lower(`origin`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `reactivateUnexecutedChatItems`(`nowTs`: kotlin.Long): kotlin.UInt {
            return FfiConverterUInt.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_reactivate_unexecuted_chat_items(
        it,

        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `reconcileIncomingNotification`(`bank`: kotlin.String, `amountUzs`: kotlin.Long, `timestampMs`: kotlin.Long, `rawHash`: kotlin.String): ReconcileResult {
            return FfiConverterTypeReconcileResult.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_reconcile_incoming_notification(
        it,

        FfiConverterString.lower(`bank`),
        FfiConverterLong.lower(`amountUzs`),
        FfiConverterLong.lower(`timestampMs`),
        FfiConverterString.lower(`rawHash`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `recordIncomingTransfer`(`cardId`: kotlin.String, `senderDisplay`: kotlin.String, `amountTiyin`: kotlin.Long, `nowTs`: kotlin.Long): TransactionReceipt {
            return FfiConverterTypeTransactionReceipt.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_record_incoming_transfer(
        it,

        FfiConverterString.lower(`cardId`),
        FfiConverterString.lower(`senderDisplay`),
        FfiConverterLong.lower(`amountTiyin`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `recordIncomingTransferDedup`(`cardId`: kotlin.String, `senderDisplay`: kotlin.String, `amountTiyin`: kotlin.Long, `nowTs`: kotlin.Long, `rawHash`: kotlin.String): TransactionReceipt? {
            return FfiConverterOptionalTypeTransactionReceipt.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_record_incoming_transfer_dedup(
        it,

        FfiConverterString.lower(`cardId`),
        FfiConverterString.lower(`senderDisplay`),
        FfiConverterLong.lower(`amountTiyin`),
        FfiConverterLong.lower(`nowTs`),
        FfiConverterString.lower(`rawHash`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `registerBiometricConfirmationPubkeyHex`(`pubkeyDerHex`: kotlin.String)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_register_biometric_confirmation_pubkey_hex(
        it,

        FfiConverterString.lower(`pubkeyDerHex`),_status)
}
    }

    @Throws(CoreException::class)override fun `registerConfirmationPublicKey`(`publicKeyDer`: kotlin.ByteArray)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_register_confirmation_public_key(
        it,

        FfiConverterByteArray.lower(`publicKeyDer`),_status)
}
    }

    @Throws(CoreException::class)override fun `registerModel`(`kind`: ModelKind, `modelId`: kotlin.String, `path`: kotlin.String, `sha256`: kotlin.String, `sizeBytes`: kotlin.Long, `license`: kotlin.String, `nowTs`: kotlin.Long): ModelRecord {
            return FfiConverterTypeModelRecord.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_register_model(
        it,

        FfiConverterTypeModelKind.lower(`kind`),
        FfiConverterString.lower(`modelId`),
        FfiConverterString.lower(`path`),
        FfiConverterString.lower(`sha256`),
        FfiConverterLong.lower(`sizeBytes`),
        FfiConverterString.lower(`license`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `rephraseChatItemRu`(`chatItemId`: kotlin.String): kotlin.String {
            return FfiConverterString.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_rephrase_chat_item_ru(
        it,

        FfiConverterString.lower(`chatItemId`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `searchTransactions`(`query`: kotlin.String, `cardId`: kotlin.String?, `limit`: kotlin.UInt): List<TransactionRecord> {
            return FfiConverterSequenceTypeTransactionRecord.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_search_transactions(
        it,

        FfiConverterString.lower(`query`),
        FfiConverterOptionalString.lower(`cardId`),
        FfiConverterUInt.lower(`limit`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `setDefaultCard`(`cardId`: kotlin.String): Card {
            return FfiConverterTypeCard.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_set_default_card(
        it,

        FfiConverterString.lower(`cardId`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `setRailMode`(`mode`: RailMode)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_set_rail_mode(
        it,

        FfiConverterTypeRailMode.lower(`mode`),_status)
}
    }

    @Throws(CoreException::class)override fun `speakerDeleteProfile`()
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_speaker_delete_profile(
        it,
        _status)
}
    }

    @Throws(CoreException::class)override fun `speakerEnrollAddSample`(`embedding`: List<kotlin.Float>, `modelId`: kotlin.String, `nowTs`: kotlin.Long): SpeakerEnrollmentState {
            return FfiConverterTypeSpeakerEnrollmentState.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_speaker_enroll_add_sample(
        it,

        FfiConverterSequenceFloat.lower(`embedding`),
        FfiConverterString.lower(`modelId`),
        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `speakerEnrollFinish`(`nowTs`: kotlin.Long): SpeakerProfileInfo {
            return FfiConverterTypeSpeakerProfileInfo.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_speaker_enroll_finish(
        it,

        FfiConverterLong.lower(`nowTs`),_status)
}
    }
    )
    }

    override fun `speakerProfileInfo`(): SpeakerProfileInfo? {
            return FfiConverterOptionalTypeSpeakerProfileInfo.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_speaker_profile_info(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `speakerSetEnforceOwner`(`enforce`: kotlin.Boolean)
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_speaker_set_enforce_owner(
        it,

        FfiConverterBoolean.lower(`enforce`),_status)
}
    }

    @Throws(CoreException::class)override fun `speakerVerify`(`embedding`: List<kotlin.Float>, `modelId`: kotlin.String): SpeakerDecision {
            return FfiConverterTypeSpeakerDecision.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_speaker_verify(
        it,

        FfiConverterSequenceFloat.lower(`embedding`),
        FfiConverterString.lower(`modelId`),_status)
}
    }
    )
    }

    override fun `supportedUzbekBanks`(): List<UzbekBankApp> {
            return FfiConverterSequenceTypeUzbekBankApp.lift(
    callWithHandle {
    uniffiRustCall() { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_supported_uzbek_banks(
        it,
        _status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `updateHandoffTargetBank`(`pendingTxId`: kotlin.String, `targetBank`: kotlin.String): HandoffInstruction {
            return FfiConverterTypeHandoffInstruction.lift(
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_update_handoff_target_bank(
        it,

        FfiConverterString.lower(`pendingTxId`),
        FfiConverterString.lower(`targetBank`),_status)
}
    }
    )
    }

    @Throws(CoreException::class)override fun `wipeAllData`()
        = 
    callWithHandle {
    uniffiRustCallWithError(CoreException) { _status ->
    UniffiLib.uniffi_argon_core_fn_method_argoncore_wipe_all_data(
        it,
        _status)
}
    }

    companion object

}

public object FfiConverterTypeArgonCore: FfiConverter<ArgonCore, Long> {
    override fun lower(value: ArgonCore): Long {
        return value.uniffiCloneHandle()
    }

    override fun lift(value: Long): ArgonCore {
        return ArgonCore(UniffiWithHandle, value)
    }

    override fun read(buf: ByteBuffer): ArgonCore {
        return lift(buf.getLong())
    }

    override fun allocationSize(value: ArgonCore) = 8UL

    override fun write(value: ArgonCore, buf: ByteBuffer) {
        buf.putLong(lower(value))
    }
}

data class Card (
    var `id`: kotlin.String
    , 
    var `panMasked`: kotlin.String
    , 
    var `cardLast4`: kotlin.String
    , 
    var `network`: CardNetwork
    , 
    var `issuerName`: kotlin.String?
    , 
    var `balanceTiyin`: kotlin.Long
    , 
    var `isDefault`: kotlin.Boolean

){

    companion object
}

public object FfiConverterTypeCard: FfiConverterRustBuffer<Card> {
    override fun read(buf: ByteBuffer): Card {
        return Card(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeCardNetwork.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: Card) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`panMasked`) +
            FfiConverterString.allocationSize(value.`cardLast4`) +
            FfiConverterTypeCardNetwork.allocationSize(value.`network`) +
            FfiConverterOptionalString.allocationSize(value.`issuerName`) +
            FfiConverterLong.allocationSize(value.`balanceTiyin`) +
            FfiConverterBoolean.allocationSize(value.`isDefault`)
    )

    override fun write(value: Card, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterString.write(value.`panMasked`, buf)
            FfiConverterString.write(value.`cardLast4`, buf)
            FfiConverterTypeCardNetwork.write(value.`network`, buf)
            FfiConverterOptionalString.write(value.`issuerName`, buf)
            FfiConverterLong.write(value.`balanceTiyin`, buf)
            FfiConverterBoolean.write(value.`isDefault`, buf)
    }
}

data class CardInspectionResult (
    var `network`: CardNetwork
    , 
    var `issuerName`: kotlin.String?
    , 
    var `isLengthComplete`: kotlin.Boolean
    , 
    var `isLuhnValid`: kotlin.Boolean
    , 
    var `panMaskedPreview`: kotlin.String
    , 
    var `cardLast4`: kotlin.String?

){

    companion object
}

public object FfiConverterTypeCardInspectionResult: FfiConverterRustBuffer<CardInspectionResult> {
    override fun read(buf: ByteBuffer): CardInspectionResult {
        return CardInspectionResult(
            FfiConverterTypeCardNetwork.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: CardInspectionResult) = (
            FfiConverterTypeCardNetwork.allocationSize(value.`network`) +
            FfiConverterOptionalString.allocationSize(value.`issuerName`) +
            FfiConverterBoolean.allocationSize(value.`isLengthComplete`) +
            FfiConverterBoolean.allocationSize(value.`isLuhnValid`) +
            FfiConverterString.allocationSize(value.`panMaskedPreview`) +
            FfiConverterOptionalString.allocationSize(value.`cardLast4`)
    )

    override fun write(value: CardInspectionResult, buf: ByteBuffer) {
            FfiConverterTypeCardNetwork.write(value.`network`, buf)
            FfiConverterOptionalString.write(value.`issuerName`, buf)
            FfiConverterBoolean.write(value.`isLengthComplete`, buf)
            FfiConverterBoolean.write(value.`isLuhnValid`, buf)
            FfiConverterString.write(value.`panMaskedPreview`, buf)
            FfiConverterOptionalString.write(value.`cardLast4`, buf)
    }
}

data class CategorySpendSummary (
    var `category`: kotlin.String
    , 
    var `totalAmountTiyin`: kotlin.Long
    , 
    var `txCount`: kotlin.Long

){

    companion object
}

public object FfiConverterTypeCategorySpendSummary: FfiConverterRustBuffer<CategorySpendSummary> {
    override fun read(buf: ByteBuffer): CategorySpendSummary {
        return CategorySpendSummary(
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: CategorySpendSummary) = (
            FfiConverterString.allocationSize(value.`category`) +
            FfiConverterLong.allocationSize(value.`totalAmountTiyin`) +
            FfiConverterLong.allocationSize(value.`txCount`)
    )

    override fun write(value: CategorySpendSummary, buf: ByteBuffer) {
            FfiConverterString.write(value.`category`, buf)
            FfiConverterLong.write(value.`totalAmountTiyin`, buf)
            FfiConverterLong.write(value.`txCount`, buf)
    }
}

data class ChatItem (
    var `id`: kotlin.String
    , 
    var `role`: kotlin.String
    , 
    var `triggerKind`: kotlin.String?
    , 
    var `triggerRefId`: kotlin.String?
    , 
    var `triggerScope`: kotlin.String?
    , 
    var `bodyText`: kotlin.String
    , 
    var `status`: kotlin.String
    , 
    var `remindAt`: kotlin.Long?
    , 
    var `pendingTxId`: kotlin.String?
    , 
    var `createdAt`: kotlin.Long

){

    companion object
}

public object FfiConverterTypeChatItem: FfiConverterRustBuffer<ChatItem> {
    override fun read(buf: ByteBuffer): ChatItem {
        return ChatItem(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalLong.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: ChatItem) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`role`) +
            FfiConverterOptionalString.allocationSize(value.`triggerKind`) +
            FfiConverterOptionalString.allocationSize(value.`triggerRefId`) +
            FfiConverterOptionalString.allocationSize(value.`triggerScope`) +
            FfiConverterString.allocationSize(value.`bodyText`) +
            FfiConverterString.allocationSize(value.`status`) +
            FfiConverterOptionalLong.allocationSize(value.`remindAt`) +
            FfiConverterOptionalString.allocationSize(value.`pendingTxId`) +
            FfiConverterLong.allocationSize(value.`createdAt`)
    )

    override fun write(value: ChatItem, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterString.write(value.`role`, buf)
            FfiConverterOptionalString.write(value.`triggerKind`, buf)
            FfiConverterOptionalString.write(value.`triggerRefId`, buf)
            FfiConverterOptionalString.write(value.`triggerScope`, buf)
            FfiConverterString.write(value.`bodyText`, buf)
            FfiConverterString.write(value.`status`, buf)
            FfiConverterOptionalLong.write(value.`remindAt`, buf)
            FfiConverterOptionalString.write(value.`pendingTxId`, buf)
            FfiConverterLong.write(value.`createdAt`, buf)
    }
}

data class ContactCandidate (
    var `contactId`: kotlin.String
    , 
    var `displayName`: kotlin.String
    , 
    var `cardPanMasked`: kotlin.String
    , 
    var `network`: CardNetwork

){

    companion object
}

public object FfiConverterTypeContactCandidate: FfiConverterRustBuffer<ContactCandidate> {
    override fun read(buf: ByteBuffer): ContactCandidate {
        return ContactCandidate(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeCardNetwork.read(buf),
        )
    }

    override fun allocationSize(value: ContactCandidate) = (
            FfiConverterString.allocationSize(value.`contactId`) +
            FfiConverterString.allocationSize(value.`displayName`) +
            FfiConverterString.allocationSize(value.`cardPanMasked`) +
            FfiConverterTypeCardNetwork.allocationSize(value.`network`)
    )

    override fun write(value: ContactCandidate, buf: ByteBuffer) {
            FfiConverterString.write(value.`contactId`, buf)
            FfiConverterString.write(value.`displayName`, buf)
            FfiConverterString.write(value.`cardPanMasked`, buf)
            FfiConverterTypeCardNetwork.write(value.`network`, buf)
    }
}

data class ContactRecord (
    var `id`: kotlin.String
    , 
    var `displayName`: kotlin.String
    , 
    var `cardPanMasked`: kotlin.String
    , 
    var `cardToken`: kotlin.String
    , 
    var `network`: CardNetwork
    , 
    var `aliasesRu`: List<kotlin.String>

){

    companion object
}

public object FfiConverterTypeContactRecord: FfiConverterRustBuffer<ContactRecord> {
    override fun read(buf: ByteBuffer): ContactRecord {
        return ContactRecord(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeCardNetwork.read(buf),
            FfiConverterSequenceString.read(buf),
        )
    }

    override fun allocationSize(value: ContactRecord) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`displayName`) +
            FfiConverterString.allocationSize(value.`cardPanMasked`) +
            FfiConverterString.allocationSize(value.`cardToken`) +
            FfiConverterTypeCardNetwork.allocationSize(value.`network`) +
            FfiConverterSequenceString.allocationSize(value.`aliasesRu`)
    )

    override fun write(value: ContactRecord, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterString.write(value.`displayName`, buf)
            FfiConverterString.write(value.`cardPanMasked`, buf)
            FfiConverterString.write(value.`cardToken`, buf)
            FfiConverterTypeCardNetwork.write(value.`network`, buf)
            FfiConverterSequenceString.write(value.`aliasesRu`, buf)
    }
}

data class CoreInfo (
    var `version`: kotlin.String
    , 
    var `schemaVersion`: kotlin.UInt
    , 
    var `experimentalEnabled`: kotlin.Boolean

){

    companion object
}

public object FfiConverterTypeCoreInfo: FfiConverterRustBuffer<CoreInfo> {
    override fun read(buf: ByteBuffer): CoreInfo {
        return CoreInfo(
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterBoolean.read(buf),
        )
    }

    override fun allocationSize(value: CoreInfo) = (
            FfiConverterString.allocationSize(value.`version`) +
            FfiConverterUInt.allocationSize(value.`schemaVersion`) +
            FfiConverterBoolean.allocationSize(value.`experimentalEnabled`)
    )

    override fun write(value: CoreInfo, buf: ByteBuffer) {
            FfiConverterString.write(value.`version`, buf)
            FfiConverterUInt.write(value.`schemaVersion`, buf)
            FfiConverterBoolean.write(value.`experimentalEnabled`, buf)
    }
}

data class ExternalPaymentHandoffPayload (
    var `rail`: PaymentRailKind
    , 
    var `pendingTxId`: kotlin.String
    , 
    var `amountTiyin`: kotlin.Long
    , 
    var `amountUzs`: kotlin.Long
    , 
    var `recipientDisplay`: kotlin.String
    , 
    var `recipientMasked`: kotlin.String
    , 
    var `deepLinkUri`: kotlin.String
    , 
    var `fallbackUrl`: kotlin.String
    , 
    var `packageName`: kotlin.String
    , 
    var `payloadHash`: kotlin.String

){

    companion object
}

public object FfiConverterTypeExternalPaymentHandoffPayload: FfiConverterRustBuffer<ExternalPaymentHandoffPayload> {
    override fun read(buf: ByteBuffer): ExternalPaymentHandoffPayload {
        return ExternalPaymentHandoffPayload(
            FfiConverterTypePaymentRailKind.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
        )
    }

    override fun allocationSize(value: ExternalPaymentHandoffPayload) = (
            FfiConverterTypePaymentRailKind.allocationSize(value.`rail`) +
            FfiConverterString.allocationSize(value.`pendingTxId`) +
            FfiConverterLong.allocationSize(value.`amountTiyin`) +
            FfiConverterLong.allocationSize(value.`amountUzs`) +
            FfiConverterString.allocationSize(value.`recipientDisplay`) +
            FfiConverterString.allocationSize(value.`recipientMasked`) +
            FfiConverterString.allocationSize(value.`deepLinkUri`) +
            FfiConverterString.allocationSize(value.`fallbackUrl`) +
            FfiConverterString.allocationSize(value.`packageName`) +
            FfiConverterString.allocationSize(value.`payloadHash`)
    )

    override fun write(value: ExternalPaymentHandoffPayload, buf: ByteBuffer) {
            FfiConverterTypePaymentRailKind.write(value.`rail`, buf)
            FfiConverterString.write(value.`pendingTxId`, buf)
            FfiConverterLong.write(value.`amountTiyin`, buf)
            FfiConverterLong.write(value.`amountUzs`, buf)
            FfiConverterString.write(value.`recipientDisplay`, buf)
            FfiConverterString.write(value.`recipientMasked`, buf)
            FfiConverterString.write(value.`deepLinkUri`, buf)
            FfiConverterString.write(value.`fallbackUrl`, buf)
            FfiConverterString.write(value.`packageName`, buf)
            FfiConverterString.write(value.`payloadHash`, buf)
    }
}

data class HandoffInstruction (
    var `pendingTxId`: kotlin.String
    , 
    var `amountUzs`: kotlin.Long
    , 
    var `amountTiyin`: kotlin.Long
    , 
    var `targetBank`: kotlin.String
    , 
    var `recipientLabel`: kotlin.String
    , 
    var `recipientCardOrPhone`: kotlin.String
    , 
    var `createdAtMs`: kotlin.Long
    , 
    var `deepLinkUri`: kotlin.String?
    , 
    var `fallbackUrl`: kotlin.String?
    , 
    var `packageName`: kotlin.String
    , 
    var `railMode`: RailMode

){

    companion object
}

public object FfiConverterTypeHandoffInstruction: FfiConverterRustBuffer<HandoffInstruction> {
    override fun read(buf: ByteBuffer): HandoffInstruction {
        return HandoffInstruction(
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterTypeRailMode.read(buf),
        )
    }

    override fun allocationSize(value: HandoffInstruction) = (
            FfiConverterString.allocationSize(value.`pendingTxId`) +
            FfiConverterLong.allocationSize(value.`amountUzs`) +
            FfiConverterLong.allocationSize(value.`amountTiyin`) +
            FfiConverterString.allocationSize(value.`targetBank`) +
            FfiConverterString.allocationSize(value.`recipientLabel`) +
            FfiConverterString.allocationSize(value.`recipientCardOrPhone`) +
            FfiConverterLong.allocationSize(value.`createdAtMs`) +
            FfiConverterOptionalString.allocationSize(value.`deepLinkUri`) +
            FfiConverterOptionalString.allocationSize(value.`fallbackUrl`) +
            FfiConverterString.allocationSize(value.`packageName`) +
            FfiConverterTypeRailMode.allocationSize(value.`railMode`)
    )

    override fun write(value: HandoffInstruction, buf: ByteBuffer) {
            FfiConverterString.write(value.`pendingTxId`, buf)
            FfiConverterLong.write(value.`amountUzs`, buf)
            FfiConverterLong.write(value.`amountTiyin`, buf)
            FfiConverterString.write(value.`targetBank`, buf)
            FfiConverterString.write(value.`recipientLabel`, buf)
            FfiConverterString.write(value.`recipientCardOrPhone`, buf)
            FfiConverterLong.write(value.`createdAtMs`, buf)
            FfiConverterOptionalString.write(value.`deepLinkUri`, buf)
            FfiConverterOptionalString.write(value.`fallbackUrl`, buf)
            FfiConverterString.write(value.`packageName`, buf)
            FfiConverterTypeRailMode.write(value.`railMode`, buf)
    }
}

data class LlmInfo (
    var `modelId`: kotlin.String
    , 
    var `promptVersion`: kotlin.String
    , 
    var `nCtx`: kotlin.UInt

){

    companion object
}

public object FfiConverterTypeLlmInfo: FfiConverterRustBuffer<LlmInfo> {
    override fun read(buf: ByteBuffer): LlmInfo {
        return LlmInfo(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: LlmInfo) = (
            FfiConverterString.allocationSize(value.`modelId`) +
            FfiConverterString.allocationSize(value.`promptVersion`) +
            FfiConverterUInt.allocationSize(value.`nCtx`)
    )

    override fun write(value: LlmInfo, buf: ByteBuffer) {
            FfiConverterString.write(value.`modelId`, buf)
            FfiConverterString.write(value.`promptVersion`, buf)
            FfiConverterUInt.write(value.`nCtx`, buf)
    }
}

data class LlmParams (
    var `nCtx`: kotlin.UInt
    , 
    var `nThreads`: kotlin.UInt
    , 
    var `nThreadsBatch`: kotlin.UInt
    , 
    var `maxTokens`: kotlin.UInt
    , 
    var `temperature`: kotlin.Float

){

    companion object
}

public object FfiConverterTypeLlmParams: FfiConverterRustBuffer<LlmParams> {
    override fun read(buf: ByteBuffer): LlmParams {
        return LlmParams(
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterFloat.read(buf),
        )
    }

    override fun allocationSize(value: LlmParams) = (
            FfiConverterUInt.allocationSize(value.`nCtx`) +
            FfiConverterUInt.allocationSize(value.`nThreads`) +
            FfiConverterUInt.allocationSize(value.`nThreadsBatch`) +
            FfiConverterUInt.allocationSize(value.`maxTokens`) +
            FfiConverterFloat.allocationSize(value.`temperature`)
    )

    override fun write(value: LlmParams, buf: ByteBuffer) {
            FfiConverterUInt.write(value.`nCtx`, buf)
            FfiConverterUInt.write(value.`nThreads`, buf)
            FfiConverterUInt.write(value.`nThreadsBatch`, buf)
            FfiConverterUInt.write(value.`maxTokens`, buf)
            FfiConverterFloat.write(value.`temperature`, buf)
    }
}

data class LlmRuntimeStats (
    var `modelId`: kotlin.String
    , 
    var `modelSizeBytes`: kotlin.ULong
    , 
    var `nCtx`: kotlin.UInt
    , 
    var `kvCacheType`: kotlin.String
    , 
    var `prefixTokensCached`: kotlin.UInt
    , 
    var `lastPromptMs`: kotlin.UInt
    , 
    var `lastGenMs`: kotlin.UInt
    , 
    var `lastTotalMs`: kotlin.UInt
    , 
    var `lastRssBytes`: kotlin.ULong
    , 
    var `lastPromptTokens`: kotlin.UInt
    , 
    var `lastGeneratedTokens`: kotlin.UInt
    , 
    var `lastDecodeTokPerSec`: kotlin.Double
    , 
    var `lastKvPartialClearOk`: kotlin.Boolean
    , 
    var `kvFallbackCount`: kotlin.ULong
    , 
    var `kvTotalTurns`: kotlin.ULong
    , 
    var `kvFallbackRate`: kotlin.Double

){

    companion object
}

public object FfiConverterTypeLlmRuntimeStats: FfiConverterRustBuffer<LlmRuntimeStats> {
    override fun read(buf: ByteBuffer): LlmRuntimeStats {
        return LlmRuntimeStats(
            FfiConverterString.read(buf),
            FfiConverterULong.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterULong.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterDouble.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterULong.read(buf),
            FfiConverterULong.read(buf),
            FfiConverterDouble.read(buf),
        )
    }

    override fun allocationSize(value: LlmRuntimeStats) = (
            FfiConverterString.allocationSize(value.`modelId`) +
            FfiConverterULong.allocationSize(value.`modelSizeBytes`) +
            FfiConverterUInt.allocationSize(value.`nCtx`) +
            FfiConverterString.allocationSize(value.`kvCacheType`) +
            FfiConverterUInt.allocationSize(value.`prefixTokensCached`) +
            FfiConverterUInt.allocationSize(value.`lastPromptMs`) +
            FfiConverterUInt.allocationSize(value.`lastGenMs`) +
            FfiConverterUInt.allocationSize(value.`lastTotalMs`) +
            FfiConverterULong.allocationSize(value.`lastRssBytes`) +
            FfiConverterUInt.allocationSize(value.`lastPromptTokens`) +
            FfiConverterUInt.allocationSize(value.`lastGeneratedTokens`) +
            FfiConverterDouble.allocationSize(value.`lastDecodeTokPerSec`) +
            FfiConverterBoolean.allocationSize(value.`lastKvPartialClearOk`) +
            FfiConverterULong.allocationSize(value.`kvFallbackCount`) +
            FfiConverterULong.allocationSize(value.`kvTotalTurns`) +
            FfiConverterDouble.allocationSize(value.`kvFallbackRate`)
    )

    override fun write(value: LlmRuntimeStats, buf: ByteBuffer) {
            FfiConverterString.write(value.`modelId`, buf)
            FfiConverterULong.write(value.`modelSizeBytes`, buf)
            FfiConverterUInt.write(value.`nCtx`, buf)
            FfiConverterString.write(value.`kvCacheType`, buf)
            FfiConverterUInt.write(value.`prefixTokensCached`, buf)
            FfiConverterUInt.write(value.`lastPromptMs`, buf)
            FfiConverterUInt.write(value.`lastGenMs`, buf)
            FfiConverterUInt.write(value.`lastTotalMs`, buf)
            FfiConverterULong.write(value.`lastRssBytes`, buf)
            FfiConverterUInt.write(value.`lastPromptTokens`, buf)
            FfiConverterUInt.write(value.`lastGeneratedTokens`, buf)
            FfiConverterDouble.write(value.`lastDecodeTokPerSec`, buf)
            FfiConverterBoolean.write(value.`lastKvPartialClearOk`, buf)
            FfiConverterULong.write(value.`kvFallbackCount`, buf)
            FfiConverterULong.write(value.`kvTotalTurns`, buf)
            FfiConverterDouble.write(value.`kvFallbackRate`, buf)
    }
}

data class ModelRecord (
    var `id`: kotlin.String
    , 
    var `kind`: ModelKind
    , 
    var `path`: kotlin.String
    , 
    var `sha256`: kotlin.String
    , 
    var `sizeBytes`: kotlin.Long
    , 
    var `license`: kotlin.String
    , 
    var `registeredAt`: kotlin.Long

){

    companion object
}

public object FfiConverterTypeModelRecord: FfiConverterRustBuffer<ModelRecord> {
    override fun read(buf: ByteBuffer): ModelRecord {
        return ModelRecord(
            FfiConverterString.read(buf),
            FfiConverterTypeModelKind.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: ModelRecord) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterTypeModelKind.allocationSize(value.`kind`) +
            FfiConverterString.allocationSize(value.`path`) +
            FfiConverterString.allocationSize(value.`sha256`) +
            FfiConverterLong.allocationSize(value.`sizeBytes`) +
            FfiConverterString.allocationSize(value.`license`) +
            FfiConverterLong.allocationSize(value.`registeredAt`)
    )

    override fun write(value: ModelRecord, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterTypeModelKind.write(value.`kind`, buf)
            FfiConverterString.write(value.`path`, buf)
            FfiConverterString.write(value.`sha256`, buf)
            FfiConverterLong.write(value.`sizeBytes`, buf)
            FfiConverterString.write(value.`license`, buf)
            FfiConverterLong.write(value.`registeredAt`, buf)
    }
}

data class NetworkEvent (
    var `id`: kotlin.Long
    , 
    var `host`: kotlin.String
    , 
    var `purpose`: kotlin.String
    , 
    var `bytes`: kotlin.Long
    , 
    var `ts`: kotlin.Long

){

    companion object
}

public object FfiConverterTypeNetworkEvent: FfiConverterRustBuffer<NetworkEvent> {
    override fun read(buf: ByteBuffer): NetworkEvent {
        return NetworkEvent(
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: NetworkEvent) = (
            FfiConverterLong.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`host`) +
            FfiConverterString.allocationSize(value.`purpose`) +
            FfiConverterLong.allocationSize(value.`bytes`) +
            FfiConverterLong.allocationSize(value.`ts`)
    )

    override fun write(value: NetworkEvent, buf: ByteBuffer) {
            FfiConverterLong.write(value.`id`, buf)
            FfiConverterString.write(value.`host`, buf)
            FfiConverterString.write(value.`purpose`, buf)
            FfiConverterLong.write(value.`bytes`, buf)
            FfiConverterLong.write(value.`ts`, buf)
    }
}

data class PendingTransaction (
    var `id`: kotlin.String
    , 
    var `sourceOrigin`: kotlin.String
    , 
    var `sourceCardId`: kotlin.String
    , 
    var `recipientContactId`: kotlin.String?
    , 
    var `recipientDisplay`: kotlin.String
    , 
    var `recipientToken`: kotlin.String
    , 
    var `amountTiyin`: kotlin.Long
    , 
    var `currency`: kotlin.String
    , 
    var `requiresBiometric`: kotlin.Boolean
    , 
    var `payloadHash`: kotlin.String
    , 
    var `status`: kotlin.String
    , 
    var `createdAt`: kotlin.Long
    , 
    var `expiresAt`: kotlin.Long

){

    companion object
}

public object FfiConverterTypePendingTransaction: FfiConverterRustBuffer<PendingTransaction> {
    override fun read(buf: ByteBuffer): PendingTransaction {
        return PendingTransaction(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterBoolean.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: PendingTransaction) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`sourceOrigin`) +
            FfiConverterString.allocationSize(value.`sourceCardId`) +
            FfiConverterOptionalString.allocationSize(value.`recipientContactId`) +
            FfiConverterString.allocationSize(value.`recipientDisplay`) +
            FfiConverterString.allocationSize(value.`recipientToken`) +
            FfiConverterLong.allocationSize(value.`amountTiyin`) +
            FfiConverterString.allocationSize(value.`currency`) +
            FfiConverterBoolean.allocationSize(value.`requiresBiometric`) +
            FfiConverterString.allocationSize(value.`payloadHash`) +
            FfiConverterString.allocationSize(value.`status`) +
            FfiConverterLong.allocationSize(value.`createdAt`) +
            FfiConverterLong.allocationSize(value.`expiresAt`)
    )

    override fun write(value: PendingTransaction, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterString.write(value.`sourceOrigin`, buf)
            FfiConverterString.write(value.`sourceCardId`, buf)
            FfiConverterOptionalString.write(value.`recipientContactId`, buf)
            FfiConverterString.write(value.`recipientDisplay`, buf)
            FfiConverterString.write(value.`recipientToken`, buf)
            FfiConverterLong.write(value.`amountTiyin`, buf)
            FfiConverterString.write(value.`currency`, buf)
            FfiConverterBoolean.write(value.`requiresBiometric`, buf)
            FfiConverterString.write(value.`payloadHash`, buf)
            FfiConverterString.write(value.`status`, buf)
            FfiConverterLong.write(value.`createdAt`, buf)
            FfiConverterLong.write(value.`expiresAt`, buf)
    }
}

data class RecurringBill (
    var `id`: kotlin.String
    , 
    var `title`: kotlin.String
    , 
    var `category`: kotlin.String
    , 
    var `recipientDisplay`: kotlin.String
    , 
    var `recipientToken`: kotlin.String
    , 
    var `expectedAmountTiyin`: kotlin.Long
    , 
    var `dueDayOfMonth`: kotlin.Int
    , 
    var `nextDueAt`: kotlin.Long
    , 
    var `lastPaidAt`: kotlin.Long?

){

    companion object
}

public object FfiConverterTypeRecurringBill: FfiConverterRustBuffer<RecurringBill> {
    override fun read(buf: ByteBuffer): RecurringBill {
        return RecurringBill(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterInt.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterOptionalLong.read(buf),
        )
    }

    override fun allocationSize(value: RecurringBill) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`title`) +
            FfiConverterString.allocationSize(value.`category`) +
            FfiConverterString.allocationSize(value.`recipientDisplay`) +
            FfiConverterString.allocationSize(value.`recipientToken`) +
            FfiConverterLong.allocationSize(value.`expectedAmountTiyin`) +
            FfiConverterInt.allocationSize(value.`dueDayOfMonth`) +
            FfiConverterLong.allocationSize(value.`nextDueAt`) +
            FfiConverterOptionalLong.allocationSize(value.`lastPaidAt`)
    )

    override fun write(value: RecurringBill, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterString.write(value.`title`, buf)
            FfiConverterString.write(value.`category`, buf)
            FfiConverterString.write(value.`recipientDisplay`, buf)
            FfiConverterString.write(value.`recipientToken`, buf)
            FfiConverterLong.write(value.`expectedAmountTiyin`, buf)
            FfiConverterInt.write(value.`dueDayOfMonth`, buf)
            FfiConverterLong.write(value.`nextDueAt`, buf)
            FfiConverterOptionalLong.write(value.`lastPaidAt`, buf)
    }
}

data class SpeakerEnrollmentState (
    var `samplesCollected`: kotlin.UInt
    , 
    var `samplesRequired`: kotlin.UInt

){

    companion object
}

public object FfiConverterTypeSpeakerEnrollmentState: FfiConverterRustBuffer<SpeakerEnrollmentState> {
    override fun read(buf: ByteBuffer): SpeakerEnrollmentState {
        return SpeakerEnrollmentState(
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: SpeakerEnrollmentState) = (
            FfiConverterUInt.allocationSize(value.`samplesCollected`) +
            FfiConverterUInt.allocationSize(value.`samplesRequired`)
    )

    override fun write(value: SpeakerEnrollmentState, buf: ByteBuffer) {
            FfiConverterUInt.write(value.`samplesCollected`, buf)
            FfiConverterUInt.write(value.`samplesRequired`, buf)
    }
}

data class SpeakerProfileInfo (
    var `modelId`: kotlin.String
    , 
    var `dim`: kotlin.UInt
    , 
    var `samples`: kotlin.UInt
    , 
    var `threshold`: kotlin.Float
    , 
    var `createdAt`: kotlin.Long

){

    companion object
}

public object FfiConverterTypeSpeakerProfileInfo: FfiConverterRustBuffer<SpeakerProfileInfo> {
    override fun read(buf: ByteBuffer): SpeakerProfileInfo {
        return SpeakerProfileInfo(
            FfiConverterString.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterUInt.read(buf),
            FfiConverterFloat.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: SpeakerProfileInfo) = (
            FfiConverterString.allocationSize(value.`modelId`) +
            FfiConverterUInt.allocationSize(value.`dim`) +
            FfiConverterUInt.allocationSize(value.`samples`) +
            FfiConverterFloat.allocationSize(value.`threshold`) +
            FfiConverterLong.allocationSize(value.`createdAt`)
    )

    override fun write(value: SpeakerProfileInfo, buf: ByteBuffer) {
            FfiConverterString.write(value.`modelId`, buf)
            FfiConverterUInt.write(value.`dim`, buf)
            FfiConverterUInt.write(value.`samples`, buf)
            FfiConverterFloat.write(value.`threshold`, buf)
            FfiConverterLong.write(value.`createdAt`, buf)
    }
}

data class TransactionReceipt (
    var `transactionId`: kotlin.String
    , 
    var `pendingTxId`: kotlin.String
    , 
    var `amountTiyin`: kotlin.Long
    , 
    var `newBalanceTiyin`: kotlin.Long
    , 
    var `executedAt`: kotlin.Long

){

    companion object
}

public object FfiConverterTypeTransactionReceipt: FfiConverterRustBuffer<TransactionReceipt> {
    override fun read(buf: ByteBuffer): TransactionReceipt {
        return TransactionReceipt(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: TransactionReceipt) = (
            FfiConverterString.allocationSize(value.`transactionId`) +
            FfiConverterString.allocationSize(value.`pendingTxId`) +
            FfiConverterLong.allocationSize(value.`amountTiyin`) +
            FfiConverterLong.allocationSize(value.`newBalanceTiyin`) +
            FfiConverterLong.allocationSize(value.`executedAt`)
    )

    override fun write(value: TransactionReceipt, buf: ByteBuffer) {
            FfiConverterString.write(value.`transactionId`, buf)
            FfiConverterString.write(value.`pendingTxId`, buf)
            FfiConverterLong.write(value.`amountTiyin`, buf)
            FfiConverterLong.write(value.`newBalanceTiyin`, buf)
            FfiConverterLong.write(value.`executedAt`, buf)
    }
}

data class TransactionRecord (
    var `id`: kotlin.String
    , 
    var `cardLast4`: kotlin.String
    , 
    var `direction`: kotlin.String
    , 
    var `amountTiyin`: kotlin.Long
    , 
    var `currency`: kotlin.String
    , 
    var `category`: kotlin.String
    , 
    var `merchantOrRecipient`: kotlin.String
    , 
    var `status`: kotlin.String
    , 
    var `occurredAt`: kotlin.Long

){

    companion object
}

public object FfiConverterTypeTransactionRecord: FfiConverterRustBuffer<TransactionRecord> {
    override fun read(buf: ByteBuffer): TransactionRecord {
        return TransactionRecord(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterLong.read(buf),
        )
    }

    override fun allocationSize(value: TransactionRecord) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`cardLast4`) +
            FfiConverterString.allocationSize(value.`direction`) +
            FfiConverterLong.allocationSize(value.`amountTiyin`) +
            FfiConverterString.allocationSize(value.`currency`) +
            FfiConverterString.allocationSize(value.`category`) +
            FfiConverterString.allocationSize(value.`merchantOrRecipient`) +
            FfiConverterString.allocationSize(value.`status`) +
            FfiConverterLong.allocationSize(value.`occurredAt`)
    )

    override fun write(value: TransactionRecord, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterString.write(value.`cardLast4`, buf)
            FfiConverterString.write(value.`direction`, buf)
            FfiConverterLong.write(value.`amountTiyin`, buf)
            FfiConverterString.write(value.`currency`, buf)
            FfiConverterString.write(value.`category`, buf)
            FfiConverterString.write(value.`merchantOrRecipient`, buf)
            FfiConverterString.write(value.`status`, buf)
            FfiConverterLong.write(value.`occurredAt`, buf)
    }
}

data class UzbekBankApp (
    var `id`: kotlin.String
    , 
    var `displayName`: kotlin.String
    , 
    var `packageName`: kotlin.String
    , 
    var `deepLinkScheme`: kotlin.String?
    , 
    var `fallbackUrl`: kotlin.String?

){

    companion object
}

public object FfiConverterTypeUzbekBankApp: FfiConverterRustBuffer<UzbekBankApp> {
    override fun read(buf: ByteBuffer): UzbekBankApp {
        return UzbekBankApp(
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterString.read(buf),
            FfiConverterOptionalString.read(buf),
            FfiConverterOptionalString.read(buf),
        )
    }

    override fun allocationSize(value: UzbekBankApp) = (
            FfiConverterString.allocationSize(value.`id`) +
            FfiConverterString.allocationSize(value.`displayName`) +
            FfiConverterString.allocationSize(value.`packageName`) +
            FfiConverterOptionalString.allocationSize(value.`deepLinkScheme`) +
            FfiConverterOptionalString.allocationSize(value.`fallbackUrl`)
    )

    override fun write(value: UzbekBankApp, buf: ByteBuffer) {
            FfiConverterString.write(value.`id`, buf)
            FfiConverterString.write(value.`displayName`, buf)
            FfiConverterString.write(value.`packageName`, buf)
            FfiConverterOptionalString.write(value.`deepLinkScheme`, buf)
            FfiConverterOptionalString.write(value.`fallbackUrl`, buf)
    }
}

data class WalletSnapshot (
    var `cards`: List<Card>
    , 
    var `totalBalanceTiyin`: kotlin.Long
    , 
    var `contacts`: List<ContactRecord>
    , 
    var `transactions`: List<TransactionRecord>
    , 
    var `recurringBills`: List<RecurringBill>
    , 
    var `chatFeed`: List<ChatItem>
    , 
    var `activeChatCount`: kotlin.UInt

){

    companion object
}

public object FfiConverterTypeWalletSnapshot: FfiConverterRustBuffer<WalletSnapshot> {
    override fun read(buf: ByteBuffer): WalletSnapshot {
        return WalletSnapshot(
            FfiConverterSequenceTypeCard.read(buf),
            FfiConverterLong.read(buf),
            FfiConverterSequenceTypeContactRecord.read(buf),
            FfiConverterSequenceTypeTransactionRecord.read(buf),
            FfiConverterSequenceTypeRecurringBill.read(buf),
            FfiConverterSequenceTypeChatItem.read(buf),
            FfiConverterUInt.read(buf),
        )
    }

    override fun allocationSize(value: WalletSnapshot) = (
            FfiConverterSequenceTypeCard.allocationSize(value.`cards`) +
            FfiConverterLong.allocationSize(value.`totalBalanceTiyin`) +
            FfiConverterSequenceTypeContactRecord.allocationSize(value.`contacts`) +
            FfiConverterSequenceTypeTransactionRecord.allocationSize(value.`transactions`) +
            FfiConverterSequenceTypeRecurringBill.allocationSize(value.`recurringBills`) +
            FfiConverterSequenceTypeChatItem.allocationSize(value.`chatFeed`) +
            FfiConverterUInt.allocationSize(value.`activeChatCount`)
    )

    override fun write(value: WalletSnapshot, buf: ByteBuffer) {
            FfiConverterSequenceTypeCard.write(value.`cards`, buf)
            FfiConverterLong.write(value.`totalBalanceTiyin`, buf)
            FfiConverterSequenceTypeContactRecord.write(value.`contacts`, buf)
            FfiConverterSequenceTypeTransactionRecord.write(value.`transactions`, buf)
            FfiConverterSequenceTypeRecurringBill.write(value.`recurringBills`, buf)
            FfiConverterSequenceTypeChatItem.write(value.`chatFeed`, buf)
            FfiConverterUInt.write(value.`activeChatCount`, buf)
    }
}

sealed class AuthProof {

    data class VoiceConfirmed(
        val `signedPayloadHash`: kotlin.String) : AuthProof()

    {

        companion object
    }

    data class BiometricOrButtonConfirmed(
        val `signedPayloadHash`: kotlin.String, 
        val `keystoreSignatureHex`: kotlin.String) : AuthProof()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeAuthProof : FfiConverterRustBuffer<AuthProof>{
    override fun read(buf: ByteBuffer): AuthProof {
        return when(buf.getInt()) {
            1 -> AuthProof.VoiceConfirmed(
                FfiConverterString.read(buf),
                )
            2 -> AuthProof.BiometricOrButtonConfirmed(
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: AuthProof): ULong = when(value) {
        is AuthProof.VoiceConfirmed -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`signedPayloadHash`)
            )
        }
        is AuthProof.BiometricOrButtonConfirmed -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`signedPayloadHash`)
                + FfiConverterString.allocationSize(value.`keystoreSignatureHex`)
            )
        }
    }

    override fun write(value: AuthProof, buf: ByteBuffer) {
        when(value) {
            is AuthProof.VoiceConfirmed -> {
                buf.putInt(1)
                FfiConverterString.write(value.`signedPayloadHash`, buf)
                Unit
            }
            is AuthProof.BiometricOrButtonConfirmed -> {
                buf.putInt(2)
                FfiConverterString.write(value.`signedPayloadHash`, buf)
                FfiConverterString.write(value.`keystoreSignatureHex`, buf)
                Unit
            }
        }.let {  }
    }
}

enum class CardNetwork {

    UZCARD,
    HUMO,
    VISA,
    MASTERCARD,
    UNKNOWN;

    companion object
}

public object FfiConverterTypeCardNetwork: FfiConverterRustBuffer<CardNetwork> {
    override fun read(buf: ByteBuffer) = try {
        CardNetwork.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: CardNetwork) = 4UL

    override fun write(value: CardNetwork, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

sealed class ChatActionOutcome {

    data class PaymentReady(
        val `pendingTx`: uniffi.argon_core.PendingTransaction) : ChatActionOutcome()

    {

        companion object
    }

    data class Snoozed(
        val `remindAt`: kotlin.Long) : ChatActionOutcome()

    {

        companion object
    }

    data class Suppressed(
        val `triggerKind`: kotlin.String, 
        val `triggerScope`: kotlin.String) : ChatActionOutcome()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeChatActionOutcome : FfiConverterRustBuffer<ChatActionOutcome>{
    override fun read(buf: ByteBuffer): ChatActionOutcome {
        return when(buf.getInt()) {
            1 -> ChatActionOutcome.PaymentReady(
                FfiConverterTypePendingTransaction.read(buf),
                )
            2 -> ChatActionOutcome.Snoozed(
                FfiConverterLong.read(buf),
                )
            3 -> ChatActionOutcome.Suppressed(
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: ChatActionOutcome): ULong = when(value) {
        is ChatActionOutcome.PaymentReady -> {
            (
                4UL
                + FfiConverterTypePendingTransaction.allocationSize(value.`pendingTx`)
            )
        }
        is ChatActionOutcome.Snoozed -> {
            (
                4UL
                + FfiConverterLong.allocationSize(value.`remindAt`)
            )
        }
        is ChatActionOutcome.Suppressed -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`triggerKind`)
                + FfiConverterString.allocationSize(value.`triggerScope`)
            )
        }
    }

    override fun write(value: ChatActionOutcome, buf: ByteBuffer) {
        when(value) {
            is ChatActionOutcome.PaymentReady -> {
                buf.putInt(1)
                FfiConverterTypePendingTransaction.write(value.`pendingTx`, buf)
                Unit
            }
            is ChatActionOutcome.Snoozed -> {
                buf.putInt(2)
                FfiConverterLong.write(value.`remindAt`, buf)
                Unit
            }
            is ChatActionOutcome.Suppressed -> {
                buf.putInt(3)
                FfiConverterString.write(value.`triggerKind`, buf)
                FfiConverterString.write(value.`triggerScope`, buf)
                Unit
            }
        }.let {  }
    }
}

enum class ChatCardAction {

    PAY_NOW,
    REMIND_LATER,
    SUPPRESS_SIMILAR;

    companion object
}

public object FfiConverterTypeChatCardAction: FfiConverterRustBuffer<ChatCardAction> {
    override fun read(buf: ByteBuffer) = try {
        ChatCardAction.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: ChatCardAction) = 4UL

    override fun write(value: ChatCardAction, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

enum class ClarificationReason {

    MISSING_PARAMETER,
    POLICY_BLOCKED,
    UNCLEAR_INTENT,
    CARD_SELECTION_NEEDED;

    companion object
}

public object FfiConverterTypeClarificationReason: FfiConverterRustBuffer<ClarificationReason> {
    override fun read(buf: ByteBuffer) = try {
        ClarificationReason.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: ClarificationReason) = 4UL

    override fun write(value: ClarificationReason, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

sealed class CommandExecutionOutcome {

    data class PendingPaymentCreated(
        val `pendingTx`: uniffi.argon_core.PendingTransaction, 
        val `summaryRu`: kotlin.String) : CommandExecutionOutcome()

    {

        companion object
    }

    data class SpendSummaryReport(
        val `category`: kotlin.String, 
        val `totalAmountTiyin`: kotlin.Long, 
        val `summaryRu`: kotlin.String) : CommandExecutionOutcome()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeCommandExecutionOutcome : FfiConverterRustBuffer<CommandExecutionOutcome>{
    override fun read(buf: ByteBuffer): CommandExecutionOutcome {
        return when(buf.getInt()) {
            1 -> CommandExecutionOutcome.PendingPaymentCreated(
                FfiConverterTypePendingTransaction.read(buf),
                FfiConverterString.read(buf),
                )
            2 -> CommandExecutionOutcome.SpendSummaryReport(
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: CommandExecutionOutcome): ULong = when(value) {
        is CommandExecutionOutcome.PendingPaymentCreated -> {
            (
                4UL
                + FfiConverterTypePendingTransaction.allocationSize(value.`pendingTx`)
                + FfiConverterString.allocationSize(value.`summaryRu`)
            )
        }
        is CommandExecutionOutcome.SpendSummaryReport -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`category`)
                + FfiConverterLong.allocationSize(value.`totalAmountTiyin`)
                + FfiConverterString.allocationSize(value.`summaryRu`)
            )
        }
    }

    override fun write(value: CommandExecutionOutcome, buf: ByteBuffer) {
        when(value) {
            is CommandExecutionOutcome.PendingPaymentCreated -> {
                buf.putInt(1)
                FfiConverterTypePendingTransaction.write(value.`pendingTx`, buf)
                FfiConverterString.write(value.`summaryRu`, buf)
                Unit
            }
            is CommandExecutionOutcome.SpendSummaryReport -> {
                buf.putInt(2)
                FfiConverterString.write(value.`category`, buf)
                FfiConverterLong.write(value.`totalAmountTiyin`, buf)
                FfiConverterString.write(value.`summaryRu`, buf)
                Unit
            }
        }.let {  }
    }
}

sealed class CommandProposal {

    data class PaymentProposed(
        val `pendingTx`: uniffi.argon_core.PendingTransaction, 
        val `summaryRu`: kotlin.String, 
        val `tier`: uniffi.argon_core.ParseTier) : CommandProposal()

    {

        companion object
    }

    data class SpendSummary(
        val `category`: kotlin.String, 
        val `totalAmountTiyin`: kotlin.Long, 
        val `summaryRu`: kotlin.String, 
        val `tier`: uniffi.argon_core.ParseTier) : CommandProposal()

    {

        companion object
    }

    data class Disambiguation(
        val `alias`: kotlin.String, 
        val `candidates`: List<uniffi.argon_core.ContactCandidate>, 
        val `amountTiyin`: kotlin.Long, 
        val `tier`: uniffi.argon_core.ParseTier) : CommandProposal()

    {

        companion object
    }

    data class BillScheduleProposed(
        val `title`: kotlin.String, 
        val `category`: kotlin.String, 
        val `recipientDisplay`: kotlin.String, 
        val `recipientToken`: kotlin.String, 
        val `amountTiyin`: kotlin.Long, 
        val `dueDayOfMonth`: kotlin.Int, 
        val `summaryRu`: kotlin.String, 
        val `tier`: uniffi.argon_core.ParseTier) : CommandProposal()

    {

        companion object
    }

    data class NeedsClarification(
        val `questionRu`: kotlin.String, 
        val `reason`: uniffi.argon_core.ClarificationReason) : CommandProposal()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeCommandProposal : FfiConverterRustBuffer<CommandProposal>{
    override fun read(buf: ByteBuffer): CommandProposal {
        return when(buf.getInt()) {
            1 -> CommandProposal.PaymentProposed(
                FfiConverterTypePendingTransaction.read(buf),
                FfiConverterString.read(buf),
                FfiConverterTypeParseTier.read(buf),
                )
            2 -> CommandProposal.SpendSummary(
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterString.read(buf),
                FfiConverterTypeParseTier.read(buf),
                )
            3 -> CommandProposal.Disambiguation(
                FfiConverterString.read(buf),
                FfiConverterSequenceTypeContactCandidate.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterTypeParseTier.read(buf),
                )
            4 -> CommandProposal.BillScheduleProposed(
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterInt.read(buf),
                FfiConverterString.read(buf),
                FfiConverterTypeParseTier.read(buf),
                )
            5 -> CommandProposal.NeedsClarification(
                FfiConverterString.read(buf),
                FfiConverterTypeClarificationReason.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: CommandProposal): ULong = when(value) {
        is CommandProposal.PaymentProposed -> {
            (
                4UL
                + FfiConverterTypePendingTransaction.allocationSize(value.`pendingTx`)
                + FfiConverterString.allocationSize(value.`summaryRu`)
                + FfiConverterTypeParseTier.allocationSize(value.`tier`)
            )
        }
        is CommandProposal.SpendSummary -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`category`)
                + FfiConverterLong.allocationSize(value.`totalAmountTiyin`)
                + FfiConverterString.allocationSize(value.`summaryRu`)
                + FfiConverterTypeParseTier.allocationSize(value.`tier`)
            )
        }
        is CommandProposal.Disambiguation -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`alias`)
                + FfiConverterSequenceTypeContactCandidate.allocationSize(value.`candidates`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
                + FfiConverterTypeParseTier.allocationSize(value.`tier`)
            )
        }
        is CommandProposal.BillScheduleProposed -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`title`)
                + FfiConverterString.allocationSize(value.`category`)
                + FfiConverterString.allocationSize(value.`recipientDisplay`)
                + FfiConverterString.allocationSize(value.`recipientToken`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
                + FfiConverterInt.allocationSize(value.`dueDayOfMonth`)
                + FfiConverterString.allocationSize(value.`summaryRu`)
                + FfiConverterTypeParseTier.allocationSize(value.`tier`)
            )
        }
        is CommandProposal.NeedsClarification -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`questionRu`)
                + FfiConverterTypeClarificationReason.allocationSize(value.`reason`)
            )
        }
    }

    override fun write(value: CommandProposal, buf: ByteBuffer) {
        when(value) {
            is CommandProposal.PaymentProposed -> {
                buf.putInt(1)
                FfiConverterTypePendingTransaction.write(value.`pendingTx`, buf)
                FfiConverterString.write(value.`summaryRu`, buf)
                FfiConverterTypeParseTier.write(value.`tier`, buf)
                Unit
            }
            is CommandProposal.SpendSummary -> {
                buf.putInt(2)
                FfiConverterString.write(value.`category`, buf)
                FfiConverterLong.write(value.`totalAmountTiyin`, buf)
                FfiConverterString.write(value.`summaryRu`, buf)
                FfiConverterTypeParseTier.write(value.`tier`, buf)
                Unit
            }
            is CommandProposal.Disambiguation -> {
                buf.putInt(3)
                FfiConverterString.write(value.`alias`, buf)
                FfiConverterSequenceTypeContactCandidate.write(value.`candidates`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                FfiConverterTypeParseTier.write(value.`tier`, buf)
                Unit
            }
            is CommandProposal.BillScheduleProposed -> {
                buf.putInt(4)
                FfiConverterString.write(value.`title`, buf)
                FfiConverterString.write(value.`category`, buf)
                FfiConverterString.write(value.`recipientDisplay`, buf)
                FfiConverterString.write(value.`recipientToken`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                FfiConverterInt.write(value.`dueDayOfMonth`, buf)
                FfiConverterString.write(value.`summaryRu`, buf)
                FfiConverterTypeParseTier.write(value.`tier`, buf)
                Unit
            }
            is CommandProposal.NeedsClarification -> {
                buf.putInt(5)
                FfiConverterString.write(value.`questionRu`, buf)
                FfiConverterTypeClarificationReason.write(value.`reason`, buf)
                Unit
            }
        }.let {  }
    }
}

sealed class ConfirmTransferOutcome {

    data class DemoExecuted(
        val `receipt`: uniffi.argon_core.TransactionReceipt) : ConfirmTransferOutcome()

    {

        companion object
    }

    data class SmartHandoff(
        val `instruction`: uniffi.argon_core.HandoffInstruction) : ConfirmTransferOutcome()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeConfirmTransferOutcome : FfiConverterRustBuffer<ConfirmTransferOutcome>{
    override fun read(buf: ByteBuffer): ConfirmTransferOutcome {
        return when(buf.getInt()) {
            1 -> ConfirmTransferOutcome.DemoExecuted(
                FfiConverterTypeTransactionReceipt.read(buf),
                )
            2 -> ConfirmTransferOutcome.SmartHandoff(
                FfiConverterTypeHandoffInstruction.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: ConfirmTransferOutcome): ULong = when(value) {
        is ConfirmTransferOutcome.DemoExecuted -> {
            (
                4UL
                + FfiConverterTypeTransactionReceipt.allocationSize(value.`receipt`)
            )
        }
        is ConfirmTransferOutcome.SmartHandoff -> {
            (
                4UL
                + FfiConverterTypeHandoffInstruction.allocationSize(value.`instruction`)
            )
        }
    }

    override fun write(value: ConfirmTransferOutcome, buf: ByteBuffer) {
        when(value) {
            is ConfirmTransferOutcome.DemoExecuted -> {
                buf.putInt(1)
                FfiConverterTypeTransactionReceipt.write(value.`receipt`, buf)
                Unit
            }
            is ConfirmTransferOutcome.SmartHandoff -> {
                buf.putInt(2)
                FfiConverterTypeHandoffInstruction.write(value.`instruction`, buf)
                Unit
            }
        }.let {  }
    }
}

sealed class CoreException: kotlin.Exception() {

    class ConfigException(

        val `reason`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "reason=${ `reason` }"
    }

    class StorageException(

        val `reason`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "reason=${ `reason` }"
    }

    class InvalidEncryptionKey(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class UntrustedNotificationSource(

        val `packageName`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "packageName=${ `packageName` }"
    }

    class RecipientNotFound(

        val `query`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "query=${ `query` }"
    }

    class DisambiguationRequired(

        val `alias`: kotlin.String, 

        val `candidates`: List<ContactCandidate>
        ) : CoreException() {
        override val message
            get() = "alias=${ `alias` }, candidates=${ `candidates` }"
    }

    class AmountVerificationFailed(

        val `amountTiyin`: kotlin.Long
        ) : CoreException() {
        override val message
            get() = "amountTiyin=${ `amountTiyin` }"
    }

    class InvalidAmount(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class InvalidCardNumber(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class PendingTxNotFound(

        val `txId`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "txId=${ `txId` }"
    }

    class PendingTxExpired(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class PendingTxInvalidStatus(

        val `currentStatus`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "currentStatus=${ `currentStatus` }"
    }

    class BiometricRequired(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class PayloadHashMismatch(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class AuthProofInvalid(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class InsufficientFunds(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class PaymentRailException(

        val `reason`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "reason=${ `reason` }"
    }

    class CommandNotUnderstood(

        val `reason`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "reason=${ `reason` }"
    }

    class SpeakerNotVerified(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class ModelNotLoaded(
        ) : CoreException() {
        override val message
            get() = ""
    }

    class IdempotencyKeyConflict(

        val `clientRequestId`: kotlin.String
        ) : CoreException() {
        override val message
            get() = "clientRequestId=${ `clientRequestId` }"
    }

    companion object ErrorHandler : UniffiRustCallStatusErrorHandler<CoreException> {
        override fun lift(error_buf: RustBuffer.ByValue): CoreException = FfiConverterTypeCoreError.lift(error_buf)
    }

}

public object FfiConverterTypeCoreError : FfiConverterRustBuffer<CoreException> {
    override fun read(buf: ByteBuffer): CoreException {

        return when(buf.getInt()) {
            1 -> CoreException.ConfigException(
                FfiConverterString.read(buf),
                )
            2 -> CoreException.StorageException(
                FfiConverterString.read(buf),
                )
            3 -> CoreException.InvalidEncryptionKey()
            4 -> CoreException.UntrustedNotificationSource(
                FfiConverterString.read(buf),
                )
            5 -> CoreException.RecipientNotFound(
                FfiConverterString.read(buf),
                )
            6 -> CoreException.DisambiguationRequired(
                FfiConverterString.read(buf),
                FfiConverterSequenceTypeContactCandidate.read(buf),
                )
            7 -> CoreException.AmountVerificationFailed(
                FfiConverterLong.read(buf),
                )
            8 -> CoreException.InvalidAmount()
            9 -> CoreException.InvalidCardNumber()
            10 -> CoreException.PendingTxNotFound(
                FfiConverterString.read(buf),
                )
            11 -> CoreException.PendingTxExpired()
            12 -> CoreException.PendingTxInvalidStatus(
                FfiConverterString.read(buf),
                )
            13 -> CoreException.BiometricRequired()
            14 -> CoreException.PayloadHashMismatch()
            15 -> CoreException.AuthProofInvalid()
            16 -> CoreException.InsufficientFunds()
            17 -> CoreException.PaymentRailException(
                FfiConverterString.read(buf),
                )
            18 -> CoreException.CommandNotUnderstood(
                FfiConverterString.read(buf),
                )
            19 -> CoreException.SpeakerNotVerified()
            20 -> CoreException.ModelNotLoaded()
            21 -> CoreException.IdempotencyKeyConflict(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid error enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: CoreException): ULong {
        return when(value) {
            is CoreException.ConfigException -> (
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is CoreException.StorageException -> (
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is CoreException.InvalidEncryptionKey -> (
                4UL
            )
            is CoreException.UntrustedNotificationSource -> (
                4UL
                + FfiConverterString.allocationSize(value.`packageName`)
            )
            is CoreException.RecipientNotFound -> (
                4UL
                + FfiConverterString.allocationSize(value.`query`)
            )
            is CoreException.DisambiguationRequired -> (
                4UL
                + FfiConverterString.allocationSize(value.`alias`)
                + FfiConverterSequenceTypeContactCandidate.allocationSize(value.`candidates`)
            )
            is CoreException.AmountVerificationFailed -> (
                4UL
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
            )
            is CoreException.InvalidAmount -> (
                4UL
            )
            is CoreException.InvalidCardNumber -> (
                4UL
            )
            is CoreException.PendingTxNotFound -> (
                4UL
                + FfiConverterString.allocationSize(value.`txId`)
            )
            is CoreException.PendingTxExpired -> (
                4UL
            )
            is CoreException.PendingTxInvalidStatus -> (
                4UL
                + FfiConverterString.allocationSize(value.`currentStatus`)
            )
            is CoreException.BiometricRequired -> (
                4UL
            )
            is CoreException.PayloadHashMismatch -> (
                4UL
            )
            is CoreException.AuthProofInvalid -> (
                4UL
            )
            is CoreException.InsufficientFunds -> (
                4UL
            )
            is CoreException.PaymentRailException -> (
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is CoreException.CommandNotUnderstood -> (
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
            is CoreException.SpeakerNotVerified -> (
                4UL
            )
            is CoreException.ModelNotLoaded -> (
                4UL
            )
            is CoreException.IdempotencyKeyConflict -> (
                4UL
                + FfiConverterString.allocationSize(value.`clientRequestId`)
            )
        }
    }

    override fun write(value: CoreException, buf: ByteBuffer) {
        when(value) {
            is CoreException.ConfigException -> {
                buf.putInt(1)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is CoreException.StorageException -> {
                buf.putInt(2)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is CoreException.InvalidEncryptionKey -> {
                buf.putInt(3)
                Unit
            }
            is CoreException.UntrustedNotificationSource -> {
                buf.putInt(4)
                FfiConverterString.write(value.`packageName`, buf)
                Unit
            }
            is CoreException.RecipientNotFound -> {
                buf.putInt(5)
                FfiConverterString.write(value.`query`, buf)
                Unit
            }
            is CoreException.DisambiguationRequired -> {
                buf.putInt(6)
                FfiConverterString.write(value.`alias`, buf)
                FfiConverterSequenceTypeContactCandidate.write(value.`candidates`, buf)
                Unit
            }
            is CoreException.AmountVerificationFailed -> {
                buf.putInt(7)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                Unit
            }
            is CoreException.InvalidAmount -> {
                buf.putInt(8)
                Unit
            }
            is CoreException.InvalidCardNumber -> {
                buf.putInt(9)
                Unit
            }
            is CoreException.PendingTxNotFound -> {
                buf.putInt(10)
                FfiConverterString.write(value.`txId`, buf)
                Unit
            }
            is CoreException.PendingTxExpired -> {
                buf.putInt(11)
                Unit
            }
            is CoreException.PendingTxInvalidStatus -> {
                buf.putInt(12)
                FfiConverterString.write(value.`currentStatus`, buf)
                Unit
            }
            is CoreException.BiometricRequired -> {
                buf.putInt(13)
                Unit
            }
            is CoreException.PayloadHashMismatch -> {
                buf.putInt(14)
                Unit
            }
            is CoreException.AuthProofInvalid -> {
                buf.putInt(15)
                Unit
            }
            is CoreException.InsufficientFunds -> {
                buf.putInt(16)
                Unit
            }
            is CoreException.PaymentRailException -> {
                buf.putInt(17)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is CoreException.CommandNotUnderstood -> {
                buf.putInt(18)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
            is CoreException.SpeakerNotVerified -> {
                buf.putInt(19)
                Unit
            }
            is CoreException.ModelNotLoaded -> {
                buf.putInt(20)
                Unit
            }
            is CoreException.IdempotencyKeyConflict -> {
                buf.putInt(21)
                FfiConverterString.write(value.`clientRequestId`, buf)
                Unit
            }
        }.let {  }
    }

}

sealed class IngestOutcome {

    data class RecordedExpense(
        val `transactionId`: kotlin.String, 
        val `amountTiyin`: kotlin.Long, 
        val `category`: kotlin.String) : IngestOutcome()

    {

        companion object
    }

    data class DetectedIncomingBill(
        val `chatItemId`: kotlin.String, 
        val `merchant`: kotlin.String, 
        val `amountTiyin`: kotlin.Long) : IngestOutcome()

    {

        companion object
    }

    object DuplicateIgnored : IngestOutcome()

    object UnmatchedNotification : IngestOutcome()

    object IgnoredNotAllowed : IngestOutcome()

    companion object
}

public object FfiConverterTypeIngestOutcome : FfiConverterRustBuffer<IngestOutcome>{
    override fun read(buf: ByteBuffer): IngestOutcome {
        return when(buf.getInt()) {
            1 -> IngestOutcome.RecordedExpense(
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterString.read(buf),
                )
            2 -> IngestOutcome.DetectedIncomingBill(
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                )
            3 -> IngestOutcome.DuplicateIgnored
            4 -> IngestOutcome.UnmatchedNotification
            5 -> IngestOutcome.IgnoredNotAllowed
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: IngestOutcome): ULong = when(value) {
        is IngestOutcome.RecordedExpense -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`transactionId`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
                + FfiConverterString.allocationSize(value.`category`)
            )
        }
        is IngestOutcome.DetectedIncomingBill -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`chatItemId`)
                + FfiConverterString.allocationSize(value.`merchant`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
            )
        }
        is IngestOutcome.DuplicateIgnored -> {
            (
                4UL
            )
        }
        is IngestOutcome.UnmatchedNotification -> {
            (
                4UL
            )
        }
        is IngestOutcome.IgnoredNotAllowed -> {
            (
                4UL
            )
        }
    }

    override fun write(value: IngestOutcome, buf: ByteBuffer) {
        when(value) {
            is IngestOutcome.RecordedExpense -> {
                buf.putInt(1)
                FfiConverterString.write(value.`transactionId`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                FfiConverterString.write(value.`category`, buf)
                Unit
            }
            is IngestOutcome.DetectedIncomingBill -> {
                buf.putInt(2)
                FfiConverterString.write(value.`chatItemId`, buf)
                FfiConverterString.write(value.`merchant`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                Unit
            }
            is IngestOutcome.DuplicateIgnored -> {
                buf.putInt(3)
                Unit
            }
            is IngestOutcome.UnmatchedNotification -> {
                buf.putInt(4)
                Unit
            }
            is IngestOutcome.IgnoredNotAllowed -> {
                buf.putInt(5)
                Unit
            }
        }.let {  }
    }
}

sealed class LlmStatus {

    object NotLoaded : LlmStatus()

    object Loading : LlmStatus()

    data class Ready(
        val `modelId`: kotlin.String) : LlmStatus()

    {

        companion object
    }

    data class Failed(
        val `reason`: kotlin.String) : LlmStatus()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeLlmStatus : FfiConverterRustBuffer<LlmStatus>{
    override fun read(buf: ByteBuffer): LlmStatus {
        return when(buf.getInt()) {
            1 -> LlmStatus.NotLoaded
            2 -> LlmStatus.Loading
            3 -> LlmStatus.Ready(
                FfiConverterString.read(buf),
                )
            4 -> LlmStatus.Failed(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: LlmStatus): ULong = when(value) {
        is LlmStatus.NotLoaded -> {
            (
                4UL
            )
        }
        is LlmStatus.Loading -> {
            (
                4UL
            )
        }
        is LlmStatus.Ready -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`modelId`)
            )
        }
        is LlmStatus.Failed -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`reason`)
            )
        }
    }

    override fun write(value: LlmStatus, buf: ByteBuffer) {
        when(value) {
            is LlmStatus.NotLoaded -> {
                buf.putInt(1)
                Unit
            }
            is LlmStatus.Loading -> {
                buf.putInt(2)
                Unit
            }
            is LlmStatus.Ready -> {
                buf.putInt(3)
                FfiConverterString.write(value.`modelId`, buf)
                Unit
            }
            is LlmStatus.Failed -> {
                buf.putInt(4)
                FfiConverterString.write(value.`reason`, buf)
                Unit
            }
        }.let {  }
    }
}

enum class ModelKind {

    LLM,
    STT,
    VAD,
    SPEAKER_EMBEDDING;

    companion object
}

public object FfiConverterTypeModelKind: FfiConverterRustBuffer<ModelKind> {
    override fun read(buf: ByteBuffer) = try {
        ModelKind.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: ModelKind) = 4UL

    override fun write(value: ModelKind, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

sealed class ParseTier {

    object Tier0 : ParseTier()

    data class Tier1(
        val `modelId`: kotlin.String, 
        val `latencyMs`: kotlin.UInt) : ParseTier()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeParseTier : FfiConverterRustBuffer<ParseTier>{
    override fun read(buf: ByteBuffer): ParseTier {
        return when(buf.getInt()) {
            1 -> ParseTier.Tier0
            2 -> ParseTier.Tier1(
                FfiConverterString.read(buf),
                FfiConverterUInt.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: ParseTier): ULong = when(value) {
        is ParseTier.Tier0 -> {
            (
                4UL
            )
        }
        is ParseTier.Tier1 -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`modelId`)
                + FfiConverterUInt.allocationSize(value.`latencyMs`)
            )
        }
    }

    override fun write(value: ParseTier, buf: ByteBuffer) {
        when(value) {
            is ParseTier.Tier0 -> {
                buf.putInt(1)
                Unit
            }
            is ParseTier.Tier1 -> {
                buf.putInt(2)
                FfiConverterString.write(value.`modelId`, buf)
                FfiConverterUInt.write(value.`latencyMs`, buf)
                Unit
            }
        }.let {  }
    }
}

sealed class ParsedCommandIntent {

    data class Transfer(
        val `recipientAliasRu`: kotlin.String, 
        val `amountTiyin`: kotlin.Long) : ParsedCommandIntent()

    {

        companion object
    }

    data class PayBill(
        val `billQueryRu`: kotlin.String, 
        val `amountTiyin`: kotlin.Long) : ParsedCommandIntent()

    {

        companion object
    }

    data class ScheduleBill(
        val `title`: kotlin.String, 
        val `category`: kotlin.String, 
        val `amountTiyin`: kotlin.Long, 
        val `dueDayOfMonth`: kotlin.Int) : ParsedCommandIntent()

    {

        companion object
    }

    data class QuerySpend(
        val `category`: kotlin.String) : ParsedCommandIntent()

    {

        companion object
    }

    companion object
}

public object FfiConverterTypeParsedCommandIntent : FfiConverterRustBuffer<ParsedCommandIntent>{
    override fun read(buf: ByteBuffer): ParsedCommandIntent {
        return when(buf.getInt()) {
            1 -> ParsedCommandIntent.Transfer(
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                )
            2 -> ParsedCommandIntent.PayBill(
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                )
            3 -> ParsedCommandIntent.ScheduleBill(
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterInt.read(buf),
                )
            4 -> ParsedCommandIntent.QuerySpend(
                FfiConverterString.read(buf),
                )
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: ParsedCommandIntent): ULong = when(value) {
        is ParsedCommandIntent.Transfer -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`recipientAliasRu`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
            )
        }
        is ParsedCommandIntent.PayBill -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`billQueryRu`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
            )
        }
        is ParsedCommandIntent.ScheduleBill -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`title`)
                + FfiConverterString.allocationSize(value.`category`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
                + FfiConverterInt.allocationSize(value.`dueDayOfMonth`)
            )
        }
        is ParsedCommandIntent.QuerySpend -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`category`)
            )
        }
    }

    override fun write(value: ParsedCommandIntent, buf: ByteBuffer) {
        when(value) {
            is ParsedCommandIntent.Transfer -> {
                buf.putInt(1)
                FfiConverterString.write(value.`recipientAliasRu`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                Unit
            }
            is ParsedCommandIntent.PayBill -> {
                buf.putInt(2)
                FfiConverterString.write(value.`billQueryRu`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                Unit
            }
            is ParsedCommandIntent.ScheduleBill -> {
                buf.putInt(3)
                FfiConverterString.write(value.`title`, buf)
                FfiConverterString.write(value.`category`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                FfiConverterInt.write(value.`dueDayOfMonth`, buf)
                Unit
            }
            is ParsedCommandIntent.QuerySpend -> {
                buf.putInt(4)
                FfiConverterString.write(value.`category`, buf)
                Unit
            }
        }.let {  }
    }
}

enum class PaymentRailKind {

    MOCK_LEDGER,
    CLICK,
    PAYME,
    UZUM,
    TBC_UZ,
    AVO_BANK,
    PAYNET;

    companion object
}

public object FfiConverterTypePaymentRailKind: FfiConverterRustBuffer<PaymentRailKind> {
    override fun read(buf: ByteBuffer) = try {
        PaymentRailKind.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: PaymentRailKind) = 4UL

    override fun write(value: PaymentRailKind, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

enum class RailMode {

    DEMO,
    SMART_HANDOFF;

    companion object
}

public object FfiConverterTypeRailMode: FfiConverterRustBuffer<RailMode> {
    override fun read(buf: ByteBuffer) = try {
        RailMode.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: RailMode) = 4UL

    override fun write(value: RailMode, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

sealed class ReconcileResult {

    data class Confirmed(
        val `pendingTxId`: kotlin.String, 
        val `transactionId`: kotlin.String, 
        val `bank`: kotlin.String, 
        val `amountUzs`: kotlin.Long, 
        val `amountTiyin`: kotlin.Long, 
        val `newBalanceTiyin`: kotlin.Long) : ReconcileResult()

    {

        companion object
    }

    data class DuplicateIgnored(
        val `rawHash`: kotlin.String) : ReconcileResult()

    {

        companion object
    }

    object NoMatch : ReconcileResult()

    companion object
}

public object FfiConverterTypeReconcileResult : FfiConverterRustBuffer<ReconcileResult>{
    override fun read(buf: ByteBuffer): ReconcileResult {
        return when(buf.getInt()) {
            1 -> ReconcileResult.Confirmed(
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                FfiConverterString.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterLong.read(buf),
                FfiConverterLong.read(buf),
                )
            2 -> ReconcileResult.DuplicateIgnored(
                FfiConverterString.read(buf),
                )
            3 -> ReconcileResult.NoMatch
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: ReconcileResult): ULong = when(value) {
        is ReconcileResult.Confirmed -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`pendingTxId`)
                + FfiConverterString.allocationSize(value.`transactionId`)
                + FfiConverterString.allocationSize(value.`bank`)
                + FfiConverterLong.allocationSize(value.`amountUzs`)
                + FfiConverterLong.allocationSize(value.`amountTiyin`)
                + FfiConverterLong.allocationSize(value.`newBalanceTiyin`)
            )
        }
        is ReconcileResult.DuplicateIgnored -> {
            (
                4UL
                + FfiConverterString.allocationSize(value.`rawHash`)
            )
        }
        is ReconcileResult.NoMatch -> {
            (
                4UL
            )
        }
    }

    override fun write(value: ReconcileResult, buf: ByteBuffer) {
        when(value) {
            is ReconcileResult.Confirmed -> {
                buf.putInt(1)
                FfiConverterString.write(value.`pendingTxId`, buf)
                FfiConverterString.write(value.`transactionId`, buf)
                FfiConverterString.write(value.`bank`, buf)
                FfiConverterLong.write(value.`amountUzs`, buf)
                FfiConverterLong.write(value.`amountTiyin`, buf)
                FfiConverterLong.write(value.`newBalanceTiyin`, buf)
                Unit
            }
            is ReconcileResult.DuplicateIgnored -> {
                buf.putInt(2)
                FfiConverterString.write(value.`rawHash`, buf)
                Unit
            }
            is ReconcileResult.NoMatch -> {
                buf.putInt(3)
                Unit
            }
        }.let {  }
    }
}

sealed class SpeakerDecision {

    data class Owner(
        val `score`: kotlin.Float) : SpeakerDecision()

    {

        companion object
    }

    data class NotOwner(
        val `score`: kotlin.Float) : SpeakerDecision()

    {

        companion object
    }

    object NoProfile : SpeakerDecision()

    object ModelMismatch : SpeakerDecision()

    companion object
}

public object FfiConverterTypeSpeakerDecision : FfiConverterRustBuffer<SpeakerDecision>{
    override fun read(buf: ByteBuffer): SpeakerDecision {
        return when(buf.getInt()) {
            1 -> SpeakerDecision.Owner(
                FfiConverterFloat.read(buf),
                )
            2 -> SpeakerDecision.NotOwner(
                FfiConverterFloat.read(buf),
                )
            3 -> SpeakerDecision.NoProfile
            4 -> SpeakerDecision.ModelMismatch
            else -> throw RuntimeException("invalid enum value, something is very wrong!!")
        }
    }

    override fun allocationSize(value: SpeakerDecision): ULong = when(value) {
        is SpeakerDecision.Owner -> {
            (
                4UL
                + FfiConverterFloat.allocationSize(value.`score`)
            )
        }
        is SpeakerDecision.NotOwner -> {
            (
                4UL
                + FfiConverterFloat.allocationSize(value.`score`)
            )
        }
        is SpeakerDecision.NoProfile -> {
            (
                4UL
            )
        }
        is SpeakerDecision.ModelMismatch -> {
            (
                4UL
            )
        }
    }

    override fun write(value: SpeakerDecision, buf: ByteBuffer) {
        when(value) {
            is SpeakerDecision.Owner -> {
                buf.putInt(1)
                FfiConverterFloat.write(value.`score`, buf)
                Unit
            }
            is SpeakerDecision.NotOwner -> {
                buf.putInt(2)
                FfiConverterFloat.write(value.`score`, buf)
                Unit
            }
            is SpeakerDecision.NoProfile -> {
                buf.putInt(3)
                Unit
            }
            is SpeakerDecision.ModelMismatch -> {
                buf.putInt(4)
                Unit
            }
        }.let {  }
    }
}

enum class TxOrigin {

    VOICE,
    TEXT,
    CHAT_SUGGESTION,
    RECURRING_REMINDER;

    companion object
}

public object FfiConverterTypeTxOrigin: FfiConverterRustBuffer<TxOrigin> {
    override fun read(buf: ByteBuffer) = try {
        TxOrigin.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: TxOrigin) = 4UL

    override fun write(value: TxOrigin, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

enum class VoiceConfirmationDecision {

    CONFIRMED,
    CANCELLED,
    UNCLEAR;

    companion object
}

public object FfiConverterTypeVoiceConfirmationDecision: FfiConverterRustBuffer<VoiceConfirmationDecision> {
    override fun read(buf: ByteBuffer) = try {
        VoiceConfirmationDecision.values()[buf.getInt() - 1]
    } catch (e: IndexOutOfBoundsException) {
        throw RuntimeException("invalid enum value, something is very wrong!!", e)
    }

    override fun allocationSize(value: VoiceConfirmationDecision) = 4UL

    override fun write(value: VoiceConfirmationDecision, buf: ByteBuffer) {
        buf.putInt(value.ordinal + 1)
    }
}

public interface ForeignLlm {

    fun `infer`(`prompt`: kotlin.String, `gbnf`: kotlin.String, `maxTokens`: kotlin.UInt): kotlin.String

    companion object
}

internal object uniffiCallbackInterfaceForeignLlm {
    internal object `infer`: UniffiCallbackInterfaceForeignLlmMethod0 {
        override fun callback(`uniffiHandle`: Long,`prompt`: RustBuffer.ByValue,`gbnf`: RustBuffer.ByValue,`maxTokens`: Int,`uniffiOutReturn`: RustBuffer,uniffiCallStatus: UniffiRustCallStatus,) {
            val uniffiObj = FfiConverterTypeForeignLlm.handleMap.get(uniffiHandle)
            val makeCall = { ->
                uniffiObj.`infer`(
                    FfiConverterString.lift(`prompt`),
                    FfiConverterString.lift(`gbnf`),
                    FfiConverterUInt.lift(`maxTokens`),
                )
            }
            val writeReturn = { value: kotlin.String -> uniffiOutReturn.setValue(FfiConverterString.lower(value)) }
            uniffiTraitInterfaceCallWithError(
                uniffiCallStatus,
                makeCall,
                writeReturn,
                { e: CoreException -> FfiConverterTypeCoreError.lower(e) }
            )
        }
    }

    internal object uniffiFree: UniffiCallbackInterfaceFree {
        override fun callback(handle: Long) {
            FfiConverterTypeForeignLlm.handleMap.remove(handle)
        }
    }

    internal object uniffiClone: UniffiCallbackInterfaceClone {
        override fun callback(handle: Long): Long {
            return FfiConverterTypeForeignLlm.handleMap.clone(handle)
        }
    }

    internal var vtable = UniffiVTableCallbackInterfaceForeignLlm.UniffiByValue(
        uniffiFree,
        uniffiClone,
        `infer`,
    )

    internal fun register(lib: UniffiLib) {
        lib.uniffi_argon_core_fn_init_callback_vtable_foreignllm(vtable)
    }
}

public object FfiConverterTypeForeignLlm: FfiConverterCallbackInterface<ForeignLlm>()

public object FfiConverterOptionalLong: FfiConverterRustBuffer<kotlin.Long?> {
    override fun read(buf: ByteBuffer): kotlin.Long? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterLong.read(buf)
    }

    override fun allocationSize(value: kotlin.Long?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterLong.allocationSize(value)
        }
    }

    override fun write(value: kotlin.Long?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterLong.write(value, buf)
        }
    }
}

public object FfiConverterOptionalString: FfiConverterRustBuffer<kotlin.String?> {
    override fun read(buf: ByteBuffer): kotlin.String? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterString.read(buf)
    }

    override fun allocationSize(value: kotlin.String?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterString.allocationSize(value)
        }
    }

    override fun write(value: kotlin.String?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterString.write(value, buf)
        }
    }
}

public object FfiConverterOptionalTypeChatItem: FfiConverterRustBuffer<ChatItem?> {
    override fun read(buf: ByteBuffer): ChatItem? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeChatItem.read(buf)
    }

    override fun allocationSize(value: ChatItem?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeChatItem.allocationSize(value)
        }
    }

    override fun write(value: ChatItem?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeChatItem.write(value, buf)
        }
    }
}

public object FfiConverterOptionalTypeLlmRuntimeStats: FfiConverterRustBuffer<LlmRuntimeStats?> {
    override fun read(buf: ByteBuffer): LlmRuntimeStats? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeLlmRuntimeStats.read(buf)
    }

    override fun allocationSize(value: LlmRuntimeStats?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeLlmRuntimeStats.allocationSize(value)
        }
    }

    override fun write(value: LlmRuntimeStats?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeLlmRuntimeStats.write(value, buf)
        }
    }
}

public object FfiConverterOptionalTypeSpeakerProfileInfo: FfiConverterRustBuffer<SpeakerProfileInfo?> {
    override fun read(buf: ByteBuffer): SpeakerProfileInfo? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeSpeakerProfileInfo.read(buf)
    }

    override fun allocationSize(value: SpeakerProfileInfo?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeSpeakerProfileInfo.allocationSize(value)
        }
    }

    override fun write(value: SpeakerProfileInfo?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeSpeakerProfileInfo.write(value, buf)
        }
    }
}

public object FfiConverterOptionalTypeTransactionReceipt: FfiConverterRustBuffer<TransactionReceipt?> {
    override fun read(buf: ByteBuffer): TransactionReceipt? {
        if (buf.get().toInt() == 0) {
            return null
        }
        return FfiConverterTypeTransactionReceipt.read(buf)
    }

    override fun allocationSize(value: TransactionReceipt?): ULong {
        if (value == null) {
            return 1UL
        } else {
            return 1UL + FfiConverterTypeTransactionReceipt.allocationSize(value)
        }
    }

    override fun write(value: TransactionReceipt?, buf: ByteBuffer) {
        if (value == null) {
            buf.put(0)
        } else {
            buf.put(1)
            FfiConverterTypeTransactionReceipt.write(value, buf)
        }
    }
}

public object FfiConverterSequenceFloat: FfiConverterRustBuffer<List<kotlin.Float>> {
    override fun read(buf: ByteBuffer): List<kotlin.Float> {
        val len = buf.getInt()
        return List<kotlin.Float>(len) {
            FfiConverterFloat.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.Float>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterFloat.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.Float>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterFloat.write(it, buf)
        }
    }
}

public object FfiConverterSequenceString: FfiConverterRustBuffer<List<kotlin.String>> {
    override fun read(buf: ByteBuffer): List<kotlin.String> {
        val len = buf.getInt()
        return List<kotlin.String>(len) {
            FfiConverterString.read(buf)
        }
    }

    override fun allocationSize(value: List<kotlin.String>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterString.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<kotlin.String>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterString.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeCard: FfiConverterRustBuffer<List<Card>> {
    override fun read(buf: ByteBuffer): List<Card> {
        val len = buf.getInt()
        return List<Card>(len) {
            FfiConverterTypeCard.read(buf)
        }
    }

    override fun allocationSize(value: List<Card>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeCard.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<Card>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeCard.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeCategorySpendSummary: FfiConverterRustBuffer<List<CategorySpendSummary>> {
    override fun read(buf: ByteBuffer): List<CategorySpendSummary> {
        val len = buf.getInt()
        return List<CategorySpendSummary>(len) {
            FfiConverterTypeCategorySpendSummary.read(buf)
        }
    }

    override fun allocationSize(value: List<CategorySpendSummary>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeCategorySpendSummary.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<CategorySpendSummary>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeCategorySpendSummary.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeChatItem: FfiConverterRustBuffer<List<ChatItem>> {
    override fun read(buf: ByteBuffer): List<ChatItem> {
        val len = buf.getInt()
        return List<ChatItem>(len) {
            FfiConverterTypeChatItem.read(buf)
        }
    }

    override fun allocationSize(value: List<ChatItem>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeChatItem.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<ChatItem>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeChatItem.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeContactCandidate: FfiConverterRustBuffer<List<ContactCandidate>> {
    override fun read(buf: ByteBuffer): List<ContactCandidate> {
        val len = buf.getInt()
        return List<ContactCandidate>(len) {
            FfiConverterTypeContactCandidate.read(buf)
        }
    }

    override fun allocationSize(value: List<ContactCandidate>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeContactCandidate.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<ContactCandidate>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeContactCandidate.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeContactRecord: FfiConverterRustBuffer<List<ContactRecord>> {
    override fun read(buf: ByteBuffer): List<ContactRecord> {
        val len = buf.getInt()
        return List<ContactRecord>(len) {
            FfiConverterTypeContactRecord.read(buf)
        }
    }

    override fun allocationSize(value: List<ContactRecord>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeContactRecord.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<ContactRecord>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeContactRecord.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeModelRecord: FfiConverterRustBuffer<List<ModelRecord>> {
    override fun read(buf: ByteBuffer): List<ModelRecord> {
        val len = buf.getInt()
        return List<ModelRecord>(len) {
            FfiConverterTypeModelRecord.read(buf)
        }
    }

    override fun allocationSize(value: List<ModelRecord>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeModelRecord.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<ModelRecord>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeModelRecord.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeNetworkEvent: FfiConverterRustBuffer<List<NetworkEvent>> {
    override fun read(buf: ByteBuffer): List<NetworkEvent> {
        val len = buf.getInt()
        return List<NetworkEvent>(len) {
            FfiConverterTypeNetworkEvent.read(buf)
        }
    }

    override fun allocationSize(value: List<NetworkEvent>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeNetworkEvent.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<NetworkEvent>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeNetworkEvent.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeRecurringBill: FfiConverterRustBuffer<List<RecurringBill>> {
    override fun read(buf: ByteBuffer): List<RecurringBill> {
        val len = buf.getInt()
        return List<RecurringBill>(len) {
            FfiConverterTypeRecurringBill.read(buf)
        }
    }

    override fun allocationSize(value: List<RecurringBill>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeRecurringBill.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<RecurringBill>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeRecurringBill.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeTransactionRecord: FfiConverterRustBuffer<List<TransactionRecord>> {
    override fun read(buf: ByteBuffer): List<TransactionRecord> {
        val len = buf.getInt()
        return List<TransactionRecord>(len) {
            FfiConverterTypeTransactionRecord.read(buf)
        }
    }

    override fun allocationSize(value: List<TransactionRecord>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeTransactionRecord.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<TransactionRecord>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeTransactionRecord.write(it, buf)
        }
    }
}

public object FfiConverterSequenceTypeUzbekBankApp: FfiConverterRustBuffer<List<UzbekBankApp>> {
    override fun read(buf: ByteBuffer): List<UzbekBankApp> {
        val len = buf.getInt()
        return List<UzbekBankApp>(len) {
            FfiConverterTypeUzbekBankApp.read(buf)
        }
    }

    override fun allocationSize(value: List<UzbekBankApp>): ULong {
        val sizeForLength = 4UL
        val sizeForItems = value.map { FfiConverterTypeUzbekBankApp.allocationSize(it) }.sum()
        return sizeForLength + sizeForItems
    }

    override fun write(value: List<UzbekBankApp>, buf: ByteBuffer) {
        buf.putInt(value.size)
        value.iterator().forEach {
            FfiConverterTypeUzbekBankApp.write(it, buf)
        }
    }
}
