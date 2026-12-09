package com.caros.headunit.ui.cast

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Bundle
import android.view.Surface
import com.zyfzsi.ninebotdash.core.stream.AnnexBHelper
import kotlin.math.min

/** 编码器吐出的一帧：Annex-B 码流 + 显示时间戳 + 是否关键帧。 */
data class EncodedFrame(
    val annexB: ByteArray,
    val ptsMs: Long,
    val keyframe: Boolean,
)

/**
 * H.264 Baseline 编码器（Surface 输入）。
 *
 * 用 Surface 而不是 YUV 数组：主题渲染出来的是一张 ARGB 位图，
 * 走 `lockCanvas` 直接让 GPU 拷贝进编码器，比「ARGB→YUV420→copyPixels」省 3~5ms/帧，
 * 而且不用自己处理 rowStride/pixelStride 这些厂商差异。
 *
 * 码流是 AVCC（4 字节长度前缀），送出去之前必须转 Annex-B —— 九号仪表只认起始码。
 * SPS/PPS 单独缓存一份，关键帧缺参数集时补在前面，否则丢一个包就整段花屏到下一次 IDR。
 */
class H264Encoder(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val bitrate: Int,
) {

    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var spsPps: ByteArray? = null
    private var framesSinceKeyframe = 0

    /** 编码器的输入面。渲染线程拿到它 lockCanvas → drawBitmap → unlock。 */
    var inputSurface: Surface? = null
        private set

    /** 强制下一个 GOP 从 IDR 开始：刚连上、或掷到一个大丢包之后调用。 */
    fun requestKeyframe() {
        val c = codec ?: return
        runCatching {
            c.setParameters(Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0)
            })
        }
    }

    fun start() {
        val mime = MediaFormat.MIMETYPE_VIDEO_AVC
        val format = MediaFormat.createVideoFormat(mime, width, height).apply {
            // Surface 输入必须用这个颜色格式占位，实际像素由 GPU 写
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            // 1 秒一个 IDR：仪表画面局部变化多，GOP 太长会让丢包后的脏块停留过久
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(
                MediaFormat.KEY_BITRATE_MODE,
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
            )
            // Baseline 是仪表解码器的安全区，别用 Main/High 赌兼容性
            runCatching {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline)
                setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel31)
            }
        }
        val c = MediaCodec.createEncoderByType(mime)
        c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = c.createInputSurface()
        c.start()
        codec = c
        spsPps = null
        framesSinceKeyframe = 0
    }

    /**
     * 取一帧。返回 null 表示这次没出帧（编码器还在攒）。
     * [timeoutUs] 给 0 就是纯轮询，给正数会阻塞等。
     */
    fun poll(timeoutUs: Long = 0L): EncodedFrame? {
        val c = codec ?: return null
        val index = c.dequeueOutputBuffer(bufferInfo, timeoutUs)
        if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return null
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            // csd-0 里就是 SPS+PPS，先收着，关键帧时补
            c.outputFormat.getByteBuffer("csd-0")?.let { csd ->
                val bytes = ByteArray(csd.remaining())
                csd.get(bytes)
                spsPps = AnnexBHelper.extractSpsPps(normalizeToAnnexB(bytes)) ?: spsPps
            }
            return null
        }
        if (index < 0) return null

        val outBuf = c.getOutputBuffer(index) ?: run {
            c.releaseOutputBuffer(index, false)
            return null
        }
        val size = bufferInfo.size
        if (size <= 0) {
            c.releaseOutputBuffer(index, false)
            return null
        }
        outBuf.position(bufferInfo.offset)
        outBuf.limit(bufferInfo.offset + size)
        val raw = ByteArray(size)
        outBuf.get(raw)
        c.releaseOutputBuffer(index, false)

        val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
        val ptsMs = bufferInfo.presentationTimeUs / 1000L

        if (isConfig) {
            spsPps = AnnexBHelper.extractSpsPps(normalizeToAnnexB(raw)) ?: spsPps
            return null
        }

        val keyframe = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0
        var annexB = normalizeToAnnexB(raw)
        if (keyframe) {
            annexB = AnnexBHelper.ensureKeyframeConfig(annexB, true, spsPps)
            framesSinceKeyframe = 0
        } else {
            framesSinceKeyframe++
        }
        return EncodedFrame(annexB = annexB, ptsMs = ptsMs, keyframe = keyframe)
    }

    /** 关键帧间隔是否已经过长（丢包后用来决定是否主动补一个 IDR）。 */
    fun framesSinceLastKeyframe(): Int = framesSinceKeyframe

    /**
     * 运行中改码率。车机通过 5013 的 APP 包说「降一点」时调用，
     * 不改帧率就能把带宽压下来，画面只是变糊，不会变卡。
     */
    fun applyBitrate(bps: Int) {
        val c = codec ?: return
        runCatching {
            c.setParameters(Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bps.coerceAtLeast(100_000))
            })
        }
    }

    fun stop() {
        val c = codec ?: return
        codec = null
        runCatching { c.stop() }
        runCatching { c.release() }
        runCatching { inputSurface?.release() }
        inputSurface = null
    }

    companion object {
        /**
         * 编码器有的设备给 AVCC、有的直接给 Annex-B。
         * 先看头 4 字节：`00 00 00 01` 或 `00 00 01` 就是已经是起始码了，直接用。
         */
        fun normalizeToAnnexB(raw: ByteArray): ByteArray {
            if (raw.size >= 4 &&
                raw[0] == 0.toByte() && raw[1] == 0.toByte() &&
                (raw[2] == 1.toByte() || (raw[2] == 0.toByte() && raw[3] == 1.toByte()))
            ) {
                return raw
            }
            return runCatching { AnnexBHelper.avccToAnnexB(raw) }.getOrDefault(raw)
        }

        /** 按目标帧率算「一帧最多等多久」，避免主循环空转烧 CPU。 */
        fun pollTimeoutUs(fps: Int): Long = min(8_000L, 1_000_000L / fps.coerceAtLeast(1) / 4)
    }
}
