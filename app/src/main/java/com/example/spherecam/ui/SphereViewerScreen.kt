package com.example.spherecam.ui

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.spherecam.sensors.OrientationTracker
import com.example.ui.theme.HudCardScrim
import com.example.ui.theme.ObservatoryBorder
import com.example.ui.theme.ObservatoryNavy
import com.example.ui.theme.SphereCyan
import com.example.ui.theme.SphereError
import com.example.ui.theme.SphereTeal
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/**
 * Interactive OpenGL ES 2.0 equirectangular 360x180 photo sphere viewer with lifecycle-safe
 * GLSurfaceView pause/resume, on-demand rendering, touch-drag orbit, pinch-to-zoom,
 * optional gyroscope look-around, and safe external viewer launching.
 */
@Composable
fun SphereViewerScreen(
    imageUri: Uri,
    title: String,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var textureReady by remember(imageUri) { mutableStateOf(false) }
    var loadError by remember(imageUri) { mutableStateOf<String?>(null) }
    var externalViewerError by remember { mutableStateOf<String?>(null) }

    var yawDeg by remember { mutableFloatStateOf(0f) }
    var pitchDeg by remember { mutableFloatStateOf(0f) }
    var fovDeg by remember { mutableFloatStateOf(72f) }
    var gyroLookEnabled by remember { mutableStateOf(false) }

    val orientationTracker = remember(context) { OrientationTracker(context.applicationContext) }
    val orientation by orientationTracker.snapshot.collectAsStateWithLifecycle()

    val renderer = remember { EquirectangularGlRenderer() }
    var glSurfaceView by remember { mutableStateOf<GLSurfaceView?>(null) }

    DisposableEffect(gyroLookEnabled) {
        if (gyroLookEnabled) {
            orientationTracker.start()
        } else {
            orientationTracker.stop()
        }
        onDispose { orientationTracker.stop() }
    }

    // Properly pause/resume GLSurfaceView on app backgrounding or screen-off
    DisposableEffect(lifecycleOwner, glSurfaceView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> glSurfaceView?.onResume()
                Lifecycle.Event.ON_PAUSE -> glSurfaceView?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            renderer.clearPendingBitmap()
        }
    }

    LaunchedEffect(gyroLookEnabled, orientation) {
        if (gyroLookEnabled && orientation.hasValidReading) {
            yawDeg = orientation.azimuthDeg.toFloat()
            pitchDeg = orientation.elevationDeg.toFloat().coerceIn(-85f, 85f)
        }
    }

    LaunchedEffect(imageUri) {
        loadError = null
        textureReady = false
        if (!isTrustedMediaStoreUri(imageUri)) {
            loadError = "Invalid photo sphere media URI."
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            loadDownscaledSphereBitmap(context, imageUri, maxWidth = 4096)
        }
        if (loaded == null) {
            loadError = "Unable to decode photo sphere from MediaStore."
        } else {
            renderer.setBitmap(loaded)
            textureReady = true
            glSurfaceView?.requestRender()
        }
    }

    LaunchedEffect(yawDeg, pitchDeg, fovDeg, textureReady) {
        renderer.updateView(yawDeg, pitchDeg, fovDeg)
        if (textureReady) {
            glSurfaceView?.requestRender()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObservatoryNavy),
    ) {
        if (textureReady) {
            AndroidView(
                factory = { ctx ->
                    GLSurfaceView(ctx).apply {
                        setEGLContextClientVersion(2)
                        setRenderer(renderer)
                        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                        glSurfaceView = this
                        requestRender()
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(gyroLookEnabled) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            if (!gyroLookEnabled) {
                                val sensitivity = fovDeg / size.width.coerceAtLeast(1)
                                yawDeg = (yawDeg - pan.x * sensitivity * 1.4f) % 360f
                                pitchDeg = (pitchDeg + pan.y * sensitivity * 1.4f).coerceIn(-85f, 85f)
                            }
                            if (zoom != 1f) {
                                fovDeg = (fovDeg / zoom).coerceIn(35f, 110f)
                            }
                        }
                    }
                    .testTag("sphere_gl_viewer"),
            )
        } else if (loadError != null) {
            Text(
                text = loadError!!,
                style = MaterialTheme.typography.bodyMedium,
                color = TextPrimary,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
            )
        } else {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = SphereTeal)
                Text(
                    text = "Loading 360° sphere…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                )
            }
        }

        // Top viewer bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .align(Alignment.TopCenter),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    color = HudCardScrim,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, ObservatoryBorder),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 14.dp),
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("viewer_back_button"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.cd_back),
                                tint = TextPrimary,
                            )
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.width(10.dp))

                if (orientation.sensorAvailable) {
                    Surface(
                        color = if (gyroLookEnabled) SphereTeal.copy(alpha = 0.22f) else HudCardScrim,
                        shape = CircleShape,
                        border = BorderStroke(
                            1.dp,
                            if (gyroLookEnabled) SphereTeal else ObservatoryBorder,
                        ),
                    ) {
                        IconButton(
                            onClick = { gyroLookEnabled = !gyroLookEnabled },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("viewer_gyro_button"),
                        ) {
                            Icon(
                                imageVector = if (gyroLookEnabled) {
                                    Icons.Filled.Explore
                                } else {
                                    Icons.Outlined.Explore
                                },
                                contentDescription = stringResource(R.string.cd_toggle_gyro_look),
                                tint = if (gyroLookEnabled) SphereTeal else TextPrimary,
                            )
                        }
                    }
                }
            }

            externalViewerError?.let { err ->
                Surface(
                    color = HudCardScrim,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, SphereError.copy(alpha = 0.7f)),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                }
            }
        }

        // Bottom controls: hint + Open with 360 viewer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp)
                .align(Alignment.BottomCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = HudCardScrim,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ObservatoryBorder),
            ) {
                Text(
                    text = stringResource(R.string.viewer_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            Button(
                onClick = {
                    if (!isTrustedMediaStoreUri(imageUri)) {
                        externalViewerError = "Cannot open untrusted media URI."
                        return@Button
                    }
                    externalViewerError = null
                    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(imageUri, "image/jpeg")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    val chooser = Intent.createChooser(
                        viewIntent,
                        context.getString(R.string.cd_open_external_viewer),
                    )
                    try {
                        context.startActivity(chooser)
                    } catch (_: ActivityNotFoundException) {
                        externalViewerError = "No external 360° viewer app found on this device."
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = SphereCyan,
                    contentColor = ObservatoryNavy,
                ),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("open_external_viewer_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.OpenInNew,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "Open with")
            }
        }
    }
}

internal fun isTrustedMediaStoreUri(uri: Uri): Boolean =
    uri.scheme == ContentResolver.SCHEME_CONTENT && uri.authority == MediaStore.AUTHORITY

private fun loadDownscaledSphereBitmap(
    context: Context,
    uri: Uri,
    maxWidth: Int,
): Bitmap? {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    }
    if (bounds.outWidth <= 0) return null

    var sample = 1
    while (bounds.outWidth / (sample * 2) >= maxWidth) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return resolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, opts)
    }
}

private class EquirectangularGlRenderer : GLSurfaceView.Renderer {

    private val bitmapLock = Any()
    private var pendingBitmap: Bitmap? = null

    @Volatile
    private var yawRad = 0f

    @Volatile
    private var pitchRad = 0f

    @Volatile
    private var tanHalfFov = tan(Math.toRadians(72.0 / 2.0)).toFloat()

    @Volatile
    private var aspectRatio = 1f

    private var programId = 0
    private var textureId = 0

    private val quadBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(8 * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }

    fun setBitmap(bmp: Bitmap) {
        synchronized(bitmapLock) {
            val prev = pendingBitmap
            if (prev != null && prev !== bmp && !prev.isRecycled) {
                prev.recycle()
            }
            pendingBitmap = bmp
        }
    }

    fun clearPendingBitmap() {
        synchronized(bitmapLock) {
            val prev = pendingBitmap
            if (prev != null && !prev.isRecycled) {
                prev.recycle()
            }
            pendingBitmap = null
        }
    }

    fun updateView(yawDeg: Float, pitchDeg: Float, fovDeg: Float) {
        yawRad = Math.toRadians(yawDeg.toDouble()).toFloat()
        pitchRad = Math.toRadians(pitchDeg.toDouble()).toFloat()
        tanHalfFov = tan(Math.toRadians(fovDeg / 2.0)).toFloat()
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.043f, 0.075f, 0.125f, 1f)
        programId = createProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        textureId = tex[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspectRatio = width.toFloat() / max(height, 1).toFloat()
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        val bmpToUpload: Bitmap? = synchronized(bitmapLock) {
            pendingBitmap.also { pendingBitmap = null }
        }
        if (bmpToUpload != null && !bmpToUpload.isRecycled) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmpToUpload, 0)
            bmpToUpload.recycle()
        }

        GLES20.glUseProgram(programId)
        val posLoc = GLES20.glGetAttribLocation(programId, "aPos")
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, quadBuffer)

        val yaw = yawRad
        val pitch = pitchRad
        val cy = cos(yaw)
        val sy = sin(yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)

        val fwdX = cp * sy
        val fwdY = cp * cy
        val fwdZ = sp

        val rightX = cy
        val rightY = -sy
        val rightZ = 0f

        val upX = -sp * sy
        val upY = -sp * cy
        val upZ = cp

        GLES20.glUniform3f(GLES20.glGetUniformLocation(programId, "uFwd"), fwdX, fwdY, fwdZ)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(programId, "uRight"), rightX, rightY, rightZ)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(programId, "uUp"), upX, upY, upZ)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(programId, "uTanHalfFov"), tanHalfFov)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(programId, "uAspect"), aspectRatio)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(programId, "uTex"), 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(posLoc)
    }

    private fun createProgram(vs: String, fs: String): Int {
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        return GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vShader)
            GLES20.glAttachShader(prog, fShader)
            GLES20.glLinkProgram(prog)
        }
    }

    private fun compileShader(type: Int, src: String): Int {
        return GLES20.glCreateShader(type).also { shader ->
            GLES20.glShaderSource(shader, src)
            GLES20.glCompileShader(shader)
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec2 aPos;
            varying vec2 vNdc;
            void main() {
                vNdc = aPos;
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val FRAGMENT_SHADER = """
            precision highp float;
            varying vec2 vNdc;
            uniform sampler2D uTex;
            uniform vec3 uFwd;
            uniform vec3 uRight;
            uniform vec3 uUp;
            uniform float uTanHalfFov;
            uniform float uAspect;

            const float PI = 3.14159265359;

            void main() {
                vec3 ray = normalize(
                    uFwd +
                    uRight * (vNdc.x * uAspect * uTanHalfFov) +
                    uUp * (vNdc.y * uTanHalfFov)
                );
                float lon = atan(ray.x, ray.y);
                float lat = asin(clamp(ray.z, -1.0, 1.0));
                float u = 0.5 + lon / (2.0 * PI);
                float v = 0.5 - lat / PI;
                gl_FragColor = texture2D(uTex, vec2(u, v));
            }
        """
    }
}
