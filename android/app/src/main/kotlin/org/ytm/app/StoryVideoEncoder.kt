package org.ytm.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.view.Surface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.CoroutineContext

/**
 * Encodes [StoryMotionScene] into a standards-compliant H.264/AVC MP4 video using hardware
 * [MediaCodec], [MediaMuxer], and EGL presentation timestamps so frame timing is exact and
 * independent of rendering speed.
 */
internal object StoryVideoEncoder {
    private const val MIME_AVC = MediaFormat.MIMETYPE_VIDEO_AVC
    private const val I_FRAME_INTERVAL_SEC = 1
    private const val DRAIN_TIMEOUT_US = 10_000L
    private const val EOS_DRAIN_TIMEOUT_NS = 5_000_000_000L

    private data class Profile(val width: Int, val height: Int, val bitrate: Int)

    private val PROFILES = listOf(
        Profile(StoryCardRenderer.WIDTH, StoryCardRenderer.HEIGHT, 8_000_000),
        Profile(720, 1280, 4_500_000),
    )

    suspend fun encodeToCache(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        background: StoryBackground = StoryBackground.COVER,
        customBackground: Bitmap? = null,
        showLogo: Boolean = false,
        durationMs: Long,
        fps: Int = StoryMotionTimeline.DEFAULT_FPS,
        onProgress: (Float) -> Unit = {},
    ): File = withContext(Dispatchers.Default) {
        val dir = StoryShare.prepareStoriesCacheDir(context)
        val outputFile = File(dir, "tarane-story-${StoryShare.uniqueCacheToken()}.mp4")

        var lastError: Throwable? = null
        val coroutineContext = currentCoroutineContext()
        for (profile in PROFILES) {
            coroutineContext.ensureActive()
            try {
                encodeWithProfile(
                    context = context,
                    request = request,
                    cover = cover,
                    background = background,
                    customBackground = customBackground,
                    showLogo = showLogo,
                    outputFile = outputFile,
                    width = profile.width,
                    height = profile.height,
                    bitrate = profile.bitrate,
                    durationMs = durationMs,
                    fps = fps,
                    coroutineContext = coroutineContext,
                    onProgress = onProgress,
                )
                return@withContext outputFile
            } catch (e: kotlinx.coroutines.CancellationException) {
                outputFile.delete()
                throw e
            } catch (e: Exception) {
                outputFile.delete()
                lastError = e
            } catch (e: OutOfMemoryError) {
                outputFile.delete()
                lastError = e
            }
        }
        throw lastError ?: IllegalStateException("Could not encode story video")
    }

    // Non-suspending by design so the thread-bound EGLContext stays on one thread from init to release.
    private fun encodeWithProfile(
        context: Context,
        request: StoryRequest,
        cover: Bitmap?,
        background: StoryBackground,
        customBackground: Bitmap?,
        showLogo: Boolean,
        outputFile: File,
        width: Int,
        height: Int,
        bitrate: Int,
        durationMs: Long,
        fps: Int,
        coroutineContext: CoroutineContext,
        onProgress: (Float) -> Unit,
    ) {
        val totalFrames = StoryMotionTimeline.totalFrames(durationMs, fps)
        var scene: StoryMotionScene? = null
        var frameBitmap: Bitmap? = null
        var encoder: MediaCodec? = null
        var encoderStarted = false
        var inputSurface: Surface? = null
        var egl: EglSurfaceRenderer? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var videoTrack = -1
        val bufferInfo = MediaCodec.BufferInfo()

        fun drain(endOfStream: Boolean) {
            val codec = encoder ?: return
            if (endOfStream) codec.signalEndOfInputStream()
            var lastProgressNanos = System.nanoTime()
            while (true) {
                coroutineContext.ensureActive()
                val status = codec.dequeueOutputBuffer(bufferInfo, DRAIN_TIMEOUT_US)
                when {
                    status == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (!endOfStream) break
                        check(System.nanoTime() - lastProgressNanos < EOS_DRAIN_TIMEOUT_NS) {
                            "Timed out waiting for encoder end-of-stream"
                        }
                    }
                    status == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        lastProgressNanos = System.nanoTime()
                        check(!muxerStarted) { "Encoder output format changed twice" }
                        val currentMuxer = checkNotNull(muxer)
                        videoTrack = currentMuxer.addTrack(codec.outputFormat)
                        currentMuxer.start()
                        muxerStarted = true
                    }
                    status >= 0 -> {
                        lastProgressNanos = System.nanoTime()
                        val encoded = codec.getOutputBuffer(status)
                        if (encoded != null &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            bufferInfo.size > 0 &&
                            muxerStarted
                        ) {
                            encoded.position(bufferInfo.offset)
                            encoded.limit(bufferInfo.offset + bufferInfo.size)
                            checkNotNull(muxer).writeSampleData(videoTrack, encoded, bufferInfo)
                        }
                        val eos = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                        codec.releaseOutputBuffer(status, false)
                        if (eos) break
                    }
                }
            }
        }

        try {
            val builtScene = StoryMotionScene.create(
                context = context,
                request = request,
                cover = cover,
                background = background,
                customBackground = customBackground,
                showLogo = showLogo,
                width = width,
                height = height,
            )
            scene = builtScene
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            frameBitmap = bitmap
            val frameCanvas = Canvas(bitmap)

            val format = MediaFormat.createVideoFormat(MIME_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, I_FRAME_INTERVAL_SEC)
            }

            encoder = MediaCodec.createEncoderByType(MIME_AVC)
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = encoder.createInputSurface()
            encoder.start()
            encoderStarted = true

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            egl = EglSurfaceRenderer(inputSurface, width, height)

            onProgress(0f)
            for (frameIndex in 0 until totalFrames) {
                coroutineContext.ensureActive()
                val timeMs = (frameIndex * 1000.0 / fps).toFloat()
                builtScene.drawFrame(frameCanvas, timeMs)
                val ptsNs = (frameIndex.toLong() * 1_000_000_000L) / fps
                egl.drawBitmap(bitmap, ptsNs)
                drain(endOfStream = false)
                if (frameIndex % 3 == 0 || frameIndex == totalFrames - 1) {
                    onProgress((frameIndex + 1).toFloat() / totalFrames.toFloat())
                }
            }
            drain(endOfStream = true)
            check(muxerStarted) { "Muxer never received video output format" }
            muxerStarted = false
            checkNotNull(muxer).stop()
        } finally {
            runCatching { egl?.release() }
            if (encoderStarted) {
                runCatching { encoder?.stop() }
            }
            runCatching { encoder?.release() }
            runCatching { inputSurface?.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
            frameBitmap?.recycle()
            scene?.recycle()
        }
    }
}

/**
 * Minimal GLES20 renderer that uploads an ARGB_8888 [Bitmap] onto a [MediaCodec] input [Surface]
 * and attaches an exact nanosecond presentation timestamp via [EGLExt.eglPresentationTimeANDROID].
 */
private class EglSurfaceRenderer(
    surface: Surface,
    private val width: Int,
    private val height: Int,
) {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var displayInitialized = false
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var contextCurrent = false
    private var program = 0
    private var textureId = 0
    private var posAttr = 0
    private var texAttr = 0
    private var texUniform = 0
    private var textureAllocated = false

    private val vertexBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_VERTICES.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .put(QUAD_VERTICES)
        .apply { position(0) }

    init {
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != EGL14.EGL_NO_DISPLAY) { "eglGetDisplay failed" }

            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
            displayInitialized = true

            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, configs.size, numConfigs, 0) && numConfigs[0] > 0) {
                "eglChooseConfig failed"
            }
            val config = checkNotNull(configs[0])

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, surfaceAttribs, 0)
            check(eglSurface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }

            check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "eglMakeCurrent failed" }
            contextCurrent = true

            program = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            posAttr = GLES20.glGetAttribLocation(program, "aPos")
            texAttr = GLES20.glGetAttribLocation(program, "aTex")
            texUniform = GLES20.glGetUniformLocation(program, "uTex")

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glViewport(0, 0, width, height)
        } catch (t: Throwable) {
            runCatching { release() }
            throw t
        }
    }

    fun drawBitmap(bitmap: Bitmap, presentationTimeNs: Long) {
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        if (!textureAllocated) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
            textureAllocated = true
        } else {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        }
        GLES20.glUniform1i(texUniform, 0)

        vertexBuffer.position(0)
        GLES20.glEnableVertexAttribArray(posAttr)
        GLES20.glVertexAttribPointer(posAttr, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        vertexBuffer.position(2)
        GLES20.glEnableVertexAttribArray(texAttr)
        GLES20.glVertexAttribPointer(texAttr, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        EGLExt.eglPresentationTimeANDROID(display, eglSurface, presentationTimeNs)
        check(EGL14.eglSwapBuffers(display, eglSurface)) {
            "eglSwapBuffers failed (error=0x${Integer.toHexString(EGL14.eglGetError())})"
        }
    }

    fun release() {
        if (display != EGL14.EGL_NO_DISPLAY && displayInitialized) {
            if (contextCurrent) {
                if (textureId != 0) {
                    GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
                    textureId = 0
                }
                if (program != 0) {
                    GLES20.glDeleteProgram(program)
                    program = 0
                }
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                contextCurrent = false
            }
            if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
            EGL14.eglTerminate(display)
        }
        displayInitialized = false
        contextCurrent = false
        display = EGL14.EGL_NO_DISPLAY
        context = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
    }

    private fun createProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = try {
            compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        } catch (t: Throwable) {
            GLES20.glDeleteShader(vs)
            throw t
        }
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (status[0] != GLES20.GL_TRUE) {
            GLES20.glDeleteProgram(prog)
            error("GLES program link failed")
        }
        return prog
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] != GLES20.GL_TRUE) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("GLES shader compile failed: $log")
        }
        return shader
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142

        // Interleaved (x, y, u, v): flips Android top-left Bitmap Y to OpenGL bottom-left NDC.
        private val QUAD_VERTICES = floatArrayOf(
            -1f, -1f, 0f, 1f,
            1f, -1f, 1f, 1f,
            -1f, 1f, 0f, 0f,
            1f, 1f, 1f, 0f,
        )

        private const val VERTEX_SHADER = """
            attribute vec2 aPos;
            attribute vec2 aTex;
            varying vec2 vTex;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vTex = aTex;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTex;
            varying vec2 vTex;
            void main() {
                gl_FragColor = texture2D(uTex, vTex);
            }
        """
    }
}
