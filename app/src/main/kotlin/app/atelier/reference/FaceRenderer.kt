package app.atelier.reference

import android.graphics.Bitmap
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import com.google.ar.core.AugmentedFace
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Bild der Gesichtsmalerei (R01 §10): Frontkamera als Hintergrund (oder eine Fläche, wenn die Kamera aus ist), darauf
 * jedes erkannte Gesicht als Netz von ARCore mit der Leinwand als Textur. Läuft auf dem GL-Thread der
 * [GLSurfaceView]; die übrigen Felder setzt die Oberfläche.
 */
internal class FaceRenderer(
    private val session: Session,
    private val displayRotation: () -> Int,
) : GLSurfaceView.Renderer {

    /** Neues Bild der Leinwand (premultiplied ARGB); wird beim nächsten Frame hochgeladen. */
    @Volatile var canvas: Bitmap? = null

    @Volatile var cameraOn = true

    /** Hintergrund ohne Kamera, ARGB. */
    @Volatile var background = 0xFF202020.toInt()

    /** Nächstes Bild als Foto übergeben (einmalig). */
    @Volatile var capture: ((Bitmap) -> Unit)? = null

    /** Texturkoordinaten des ersten erkannten Gesichts (einmalig, für die Hilfslinien). */
    @Volatile var onUv: ((FloatArray) -> Unit)? = null

    /** Ob gerade ein Gesicht verfolgt wird. */
    @Volatile var onTracking: ((Boolean) -> Unit)? = null

    private var cameraTexture = 0
    private var canvasTexture = 0
    private var hasCanvas = false
    private var uploaded: Bitmap? = null
    private var backgroundProgram = 0
    private var faceProgram = 0
    private var width = 0
    private var height = 0
    private var tracking = false

    private val ndc = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val cameraUv = floatBuffer(FloatArray(8))
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val mvp = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        cameraTexture = textures[0]
        canvasTexture = textures[1]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        texParameters(GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, canvasTexture)
        texParameters(GLES20.GL_TEXTURE_2D)
        backgroundProgram = program(BACKGROUND_VERTEX, BACKGROUND_FRAGMENT)
        faceProgram = program(FACE_VERTEX, FACE_FRAGMENT)
        hasCanvas = false
        uploaded = null
        session.setCameraTextureName(cameraTexture)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = width
        this.height = height
        GLES20.glViewport(0, 0, width, height)
        session.setDisplayGeometry(displayRotation(), width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val bg = background
        GLES20.glClearColor(
            (bg shr 16 and 0xFF) / 255f, (bg shr 8 and 0xFF) / 255f, (bg and 0xFF) / 255f, 1f,
        )
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val frame = runCatching { session.update() }.getOrNull() ?: return
        if (frame.hasDisplayGeometryChanged()) {
            ndc.position(0)
            cameraUv.position(0)
            frame.transformCoordinates2d(
                Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, ndc,
                Coordinates2d.TEXTURE_NORMALIZED, cameraUv,
            )
        }
        if (cameraOn && frame.timestamp != 0L) drawBackground()
        uploadCanvas()

        var seen = false
        val camera = frame.camera
        if (camera.trackingState == TrackingState.TRACKING) {
            camera.getProjectionMatrix(projection, 0, NEAR, FAR)
            camera.getViewMatrix(view, 0)
            Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
            for (face in session.getAllTrackables(AugmentedFace::class.java)) {
                if (face.trackingState != TrackingState.TRACKING) continue
                seen = true
                onUv?.let { report ->
                    val uv = face.meshTextureCoordinates
                    val copy = FloatArray(uv.remaining()).also { uv.duplicate().get(it) }
                    if (copy.size == FaceGuide.VERTICES * 2) {
                        onUv = null
                        report(copy)
                    }
                }
                if (hasCanvas) drawFace(face)
            }
        }
        if (seen != tracking) {
            tracking = seen
            onTracking?.invoke(seen)
        }
        capture?.let { deliver ->
            capture = null
            deliver(readPixels())
        }
    }

    private fun drawBackground() {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(backgroundProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(backgroundProgram, "uTexture"), 0)
        val pos = GLES20.glGetAttribLocation(backgroundProgram, "aPosition")
        val uv = GLES20.glGetAttribLocation(backgroundProgram, "aUv")
        ndc.position(0)
        cameraUv.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, ndc)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, cameraUv)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
        GLES20.glDepthMask(true)
    }

    private fun uploadCanvas() {
        val bitmap = canvas ?: return
        if (bitmap === uploaded || bitmap.isRecycled) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, canvasTexture)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)
        uploaded = bitmap
        hasCanvas = true
    }

    private fun drawFace(face: AugmentedFace) {
        face.centerPose.toMatrix(model, 0)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        val vertices = face.meshVertices
        val uvs = face.meshTextureCoordinates
        val indices = face.meshTriangleIndices
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glEnable(GLES20.GL_BLEND)
        // Leinwand premultiplied (Android-Bitmap).
        GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glUseProgram(faceProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, canvasTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(faceProgram, "uTexture"), 0)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(faceProgram, "uMvp"), 1, false, mvp, 0)
        val pos = GLES20.glGetAttribLocation(faceProgram, "aPosition")
        val uv = GLES20.glGetAttribLocation(faceProgram, "aUv")
        vertices.position(0)
        uvs.position(0)
        indices.position(0)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 0, vertices)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, uvs)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indices.limit(), GLES20.GL_UNSIGNED_SHORT, indices)
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
    }

    /** Aktuelles Bild als Bitmap (oben = oben). */
    private fun readPixels(): Bitmap {
        val buffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
        val raw = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        buffer.rewind()
        raw.copyPixelsFromBuffer(buffer)
        val flip = android.graphics.Matrix().apply { postScale(1f, -1f) }
        return Bitmap.createBitmap(raw, 0, 0, width, height, flip, false).also { if (it !== raw) raw.recycle() }
    }

    private fun texParameters(target: Int) {
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(target, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    }

    private fun program(vertex: String, fragment: String): Int {
        fun shader(type: Int, source: String): Int = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, source)
            GLES20.glCompileShader(it)
        }
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(program, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(program)
        return program
    }

    private companion object {
        const val NEAR = 0.1f
        const val FAR = 100f

        fun floatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(values)
                position(0)
            }

        const val BACKGROUND_VERTEX = """
            attribute vec2 aPosition;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() { vUv = aUv; gl_Position = vec4(aPosition, 0.0, 1.0); }
        """
        const val BACKGROUND_FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            uniform samplerExternalOES uTexture;
            varying vec2 vUv;
            void main() { gl_FragColor = texture2D(uTexture, vUv); }
        """
        const val FACE_VERTEX = """
            uniform mat4 uMvp;
            attribute vec3 aPosition;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() { vUv = aUv; gl_Position = uMvp * vec4(aPosition, 1.0); }
        """
        const val FACE_FRAGMENT = """
            precision mediump float;
            uniform sampler2D uTexture;
            varying vec2 vUv;
            void main() { gl_FragColor = texture2D(uTexture, vUv); }
        """
    }
}
