package com.baeminrefresh.app

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import android.view.Surface
import androidx.annotation.RequiresApi
import java.io.FileDescriptor
import java.nio.ByteBuffer

/**
 * 화면 + 폰 재생음(+선택: 마이크)을 함께 녹화하는 엔진. (안드로이드 10 이상)
 *
 * MediaRecorder 는 '재생음'을 입력으로 받을 수 없어서, 영상은 MediaCodec(화면 → 인코더 입력 Surface),
 * 소리는 AudioRecord(재생음 캡처 + 마이크를 섞음) → AAC 인코더, 둘을 MediaMuxer 로 mp4 에 담는다.
 *
 * 재생음 캡처의 한계(안드로이드 규칙): 음악·영상·게임 소리만 잡힌다. 전화 통화 소리, 그리고
 * '녹음 허용 안 함'으로 만든 앱(일부 OTT·금융 앱 등)의 소리는 잡히지 않는다.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class ScreenRecEngine(
    private val fd: FileDescriptor,
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val videoBitrate: Int,
    private val audioBitrate: Int,
    private val projection: MediaProjection,
    private val internalAudio: Boolean,
    private val micAudio: Boolean,
) {
    private var videoCodec: MediaCodec? = null
    private var audioCodec: MediaCodec? = null
    private var internalRec: AudioRecord? = null
    private var micRec: AudioRecord? = null
    private var muxer: MediaMuxer? = null
    private var videoThread: Thread? = null
    private var audioThread: Thread? = null

    @Volatile private var running = false
    private val lock = Object()
    private var videoTrack = -1
    private var audioTrack = -1
    private var muxerStarted = false
    private var wroteSamples = 0
    private var lastAudioPts = -1L

    /** 먹서가 시작되기 전에 나온 조각들 (트랙이 다 정해질 때까지 잠깐 보관) */
    private class Pending(val video: Boolean, val data: ByteArray, val info: MediaCodec.BufferInfo)
    private val pending = ArrayList<Pending>()

    private val hasAudio get() = audioCodec != null

    /** 준비. 화면을 그려 넣을 Surface 를 돌려준다(이걸로 VirtualDisplay 를 만든다). 실패하면 예외. */
    @SuppressLint("MissingPermission")
    fun prepare(): Surface {
        muxer = MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        val vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, videoBitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            // 화면이 멈춰 있어도 가끔 프레임을 다시 내보내게(영상 길이가 줄지 않게)
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000L / fps)
        }
        val vc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        vc.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = vc.createInputSurface()
        videoCodec = vc

        // 소리: 재생음 / 마이크 중 켜진 것만. 하나도 못 열면 소리 없이 화면만.
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(4096)
        if (internalAudio) {
            internalRec = runCatching {
                val cfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build()
                AudioRecord.Builder()
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(SAMPLE_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 4)
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build()
                    .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            }.getOrNull()
        }
        if (micAudio) {
            micRec = runCatching {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, minBuf * 2
                ).takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            }.getOrNull()
        }
        if (internalRec != null || micRec != null) {
            val af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, audioBitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAMES_PER_READ * 2 * 2 * 2)
            }
            audioCodec = runCatching {
                MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also {
                    it.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                }
            }.getOrNull()
            if (audioCodec == null) releaseAudioRecords()
        }
        return surface
    }

    /** 재생음 캡처를 실제로 열었는지 (못 열었으면 화면만 또는 마이크만) */
    val internalAudioOk: Boolean get() = internalRec != null

    fun start() {
        running = true
        videoCodec!!.start()
        audioCodec?.start()
        internalRec?.startRecording()
        micRec?.startRecording()
        videoThread = Thread({ videoLoop() }, "rec-video").apply { start() }
        if (hasAudio) audioThread = Thread({ audioLoop() }, "rec-audio").apply { start() }
    }

    /** 끝내고 파일을 마무리한다. 저장할 만한 내용이 있었으면 true */
    fun stop(): Boolean {
        if (!running) return finish()
        running = false
        // 소리 읽기가 기다리는 중이면 풀어 준다
        runCatching { internalRec?.stop() }
        runCatching { micRec?.stop() }
        runCatching { videoCodec?.signalEndOfInputStream() }
        runCatching { videoThread?.join(3000) }
        runCatching { audioThread?.join(3000) }
        return finish()
    }

    private fun finish(): Boolean {
        runCatching { videoCodec?.stop() }
        runCatching { videoCodec?.release() }
        videoCodec = null
        runCatching { audioCodec?.stop() }
        runCatching { audioCodec?.release() }
        audioCodec = null
        releaseAudioRecords()
        var ok = false
        synchronized(lock) {
            if (muxerStarted && wroteSamples > 0) ok = runCatching { muxer?.stop() }.isSuccess
            runCatching { muxer?.release() }
            muxer = null
            muxerStarted = false
        }
        return ok
    }

    private fun releaseAudioRecords() {
        internalRec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        internalRec = null
        micRec?.let { runCatching { it.stop() }; runCatching { it.release() } }
        micRec = null
    }

    // ---------------- 영상 ----------------

    private fun videoLoop() {
        val codec = videoCodec ?: return
        val info = MediaCodec.BufferInfo()
        while (true) {
            val idx = try { codec.dequeueOutputBuffer(info, 10_000L) } catch (e: Exception) { break }
            when {
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> addTrack(video = true, codec.outputFormat)
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    if (buf != null) write(video = true, buf, info)
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                // idx == INFO_TRY_AGAIN_LATER: 그냥 다시
            }
        }
    }

    // ---------------- 소리 ----------------

    private fun audioLoop() {
        val codec = audioCodec ?: return
        val internal = internalRec
        val mic = micRec
        val stereo = ShortArray(FRAMES_PER_READ * 2)
        val mono = ShortArray(FRAMES_PER_READ)
        val bytes = ByteArray(FRAMES_PER_READ * 2 * 2)
        val info = MediaCodec.BufferInfo()
        var eosSent = false
        while (true) {
            if (!running && !eosSent) {
                queueAudio(codec, bytes, 0, nowUs(), eos = true)
                eosSent = true
            }
            if (!eosSent) {
                var frames: Int
                if (internal != null) {
                    // 재생음(스테레오)을 기준으로 읽고, 마이크가 있으면 그만큼 섞는다
                    val n = internal.read(stereo, 0, stereo.size)
                    frames = if (n > 0) n / 2 else 0
                    if (frames > 0 && mic != null) {
                        val m = mic.read(mono, 0, frames, AudioRecord.READ_NON_BLOCKING)
                        for (i in 0 until maxOf(0, m)) {
                            stereo[i * 2] = clip(stereo[i * 2] + mono[i])
                            stereo[i * 2 + 1] = clip(stereo[i * 2 + 1] + mono[i])
                        }
                    }
                } else {
                    // 마이크만: 모노를 양쪽에 똑같이
                    val n = mic!!.read(mono, 0, mono.size)
                    frames = maxOf(0, n)
                    for (i in 0 until frames) {
                        stereo[i * 2] = mono[i]
                        stereo[i * 2 + 1] = mono[i]
                    }
                }
                if (frames > 0) {
                    for (i in 0 until frames * 2) {
                        val s = stereo[i].toInt()
                        bytes[i * 2] = (s and 0xFF).toByte()
                        bytes[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                    }
                    // 읽은 소리가 끝난 시각 기준으로 시작 시각을 잡는다 (영상과 같은 시계)
                    val pts = nowUs() - frames * 1_000_000L / SAMPLE_RATE
                    queueAudio(codec, bytes, frames * 4, pts, eos = false)
                } else {
                    runCatching { Thread.sleep(5) } // 읽을 게 없으면 잠깐 쉼
                }
            }
            // 인코더에서 나온 AAC 조각을 먹서로
            var ended = false
            while (true) {
                val idx = try { codec.dequeueOutputBuffer(info, if (eosSent) 10_000L else 0L) } catch (e: Exception) { ended = true; break }
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { addTrack(video = false, codec.outputFormat); continue }
                if (idx < 0) continue
                val buf = codec.getOutputBuffer(idx)
                if (buf != null) write(video = false, buf, info)
                codec.releaseOutputBuffer(idx, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { ended = true; break }
            }
            if (ended) break
        }
    }

    private fun queueAudio(codec: MediaCodec, data: ByteArray, len: Int, ptsUs: Long, eos: Boolean) {
        val idx = try { codec.dequeueInputBuffer(10_000L) } catch (e: Exception) { return }
        if (idx < 0) return // 인코더가 바쁘면 이 조각은 버림
        var pts = ptsUs.coerceAtLeast(0)
        if (pts <= lastAudioPts) pts = lastAudioPts + 1
        lastAudioPts = pts
        val buf = codec.getInputBuffer(idx) ?: return
        buf.clear()
        buf.put(data, 0, len)
        codec.queueInputBuffer(idx, 0, len, pts, if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
    }

    // ---------------- 먹서 ----------------

    private fun addTrack(video: Boolean, format: MediaFormat) {
        synchronized(lock) {
            val m = muxer ?: return
            if (muxerStarted) return
            if (video && videoTrack < 0) videoTrack = m.addTrack(format)
            if (!video && audioTrack < 0) audioTrack = m.addTrack(format)
            if (videoTrack >= 0 && (!hasAudio || audioTrack >= 0)) {
                m.start()
                muxerStarted = true
                for (p in pending) {
                    val track = if (p.video) videoTrack else audioTrack
                    runCatching { m.writeSampleData(track, ByteBuffer.wrap(p.data), p.info); wroteSamples++ }
                }
                pending.clear()
            }
        }
    }

    private fun write(video: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return
        if (info.size <= 0) return
        buf.position(info.offset)
        buf.limit(info.offset + info.size)
        synchronized(lock) {
            val m = muxer ?: return
            if (!muxerStarted) {
                // 트랙이 다 정해지기 전 조각은 복사해 뒀다가 시작할 때 쓴다 (첫 화면이 빠지지 않게)
                if (pending.size < 300) {
                    val copy = ByteArray(info.size)
                    buf.get(copy)
                    val i2 = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
                    pending.add(Pending(video, copy, i2))
                }
                return
            }
            val track = if (video) videoTrack else audioTrack
            if (track < 0) return
            runCatching { m.writeSampleData(track, buf, info); wroteSamples++ }
        }
    }

    private fun nowUs() = System.nanoTime() / 1000L

    private fun clip(v: Int): Short = v.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

    companion object {
        const val SAMPLE_RATE = 44_100
        private const val FRAMES_PER_READ = 1024
    }
}
