package com.lyrnox.qingliao.feature.media

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.io.IOException

/** 供 AppShell 通过 CompositionLocalProvider 注入媒体加载器。 */
val LocalMediaFileLoader = staticCompositionLocalOf<MediaFileLoader?> { null }

/**
 * 全局依赖兜底：宿主（T6/T4）可设置 `MediaViewerDependencies.fileLoaderProvider`，
 * 例如返回 `CachedMediaFileLoader(container.api, File(context.cacheDir, "media"))`。
 */
object MediaViewerDependencies {
    @Volatile
    var fileLoaderProvider: ((Context) -> MediaFileLoader)? = null
}

/**
 * 全屏媒体查看器入口（覆盖层）。
 * 依赖解析顺序：显式 [fileLoader] → [LocalMediaFileLoader] → [MediaViewerDependencies.fileLoaderProvider]；
 * 都未提供时展示“媒体加载失败 + 重试”，不崩溃。
 * 支持系统返回关闭；保存/分享在 IO 线程执行。
 */
@Composable
fun MediaViewer(
    request: MediaViewerRequest,
    onClose: () -> Unit,
    fileLoader: MediaFileLoader? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val injected = fileLoader ?: LocalMediaFileLoader.current
    val providerLoader = remember(context, injected) {
        injected ?: MediaViewerDependencies.fileLoaderProvider?.invoke(context)
    }
    val loader = providerLoader ?: remember {
        MediaFileLoader { _, _, _ -> Result.failure(IOException("媒体加载失败")) }
    }
    val controller = remember(request, loader) {
        MediaViewerController(
            scope = scope,
            request = request,
            loader = loader,
            saver = MediaSaveAction { file, filename, mime ->
                MediaSaver.saveToDownloads(context.applicationContext, file, filename, mime)
            },
            sharer = MediaShareAction { file, filename, mime ->
                MediaSharer.share(context.applicationContext, file, filename, mime)
            },
        )
    }
    val state by controller.state.collectAsState()
    val image by controller.image.collectAsState()

    val audioController = remember(request, loader) {
        VoicePlaybackController(
            scope = scope,
            resolveFile = { roomId, messageId ->
                loader.ensureCached(roomId, messageId, MediaKinds.AUDIO).getOrNull()
            },
            engineFactory = { ExoPlayerAudioEngine(context) },
        )
    }

    val model = remember(request, controller) {
        MediaViewerUiModel(
            roomId = request.roomId,
            messageId = request.messageId,
            kind = controller.displayKind,
            filename = controller.effectiveFilename(),
            mime = controller.effectiveMime(),
            size = request.size,
            durationSeconds = request.durationSeconds,
            failureTitle = controller.failureTitle(),
        )
    }

    LaunchedEffect(request, loader) { controller.load() }
    DisposableEffect(request, controller) {
        onDispose { controller.release() }
    }
    DisposableEffect(request, audioController) {
        onDispose { audioController.release() }
    }
    BackHandler(onBack = onClose)

    MediaViewerScreen(
        model = model,
        state = state,
        image = image,
        audioController = audioController,
        onClose = onClose,
        onRetry = { controller.retry() },
        onSave = { controller.save() },
        onShare = { controller.share() },
        onConsumeNotice = { controller.consumeNotice() },
        onConsumeError = { controller.consumeError() },
    )
}
