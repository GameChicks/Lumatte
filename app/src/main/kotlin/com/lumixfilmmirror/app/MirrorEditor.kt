@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.lumixfilmmirror.app

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.Role
import com.lumixfilmmirror.design.LocalFilmMaterials
import com.lumixfilmmirror.design.MirrorFonts
import com.lumixfilmmirror.media.ExportDestination
import com.lumixfilmmirror.media.ProcessingCatalogue
import com.lumixfilmmirror.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun MirrorEditor(state: WorkspaceState, workspace: WorkspaceViewModel, onBack: () -> Unit,
    onImport: () -> Unit, onChooseLut: (Boolean) -> Unit, onNext: () -> Unit) {
    val tones = LocalFilmMaterials.current
    var tool by rememberSaveable { mutableStateOf("adjust") }
    var options by rememberSaveable { mutableStateOf(false) }
    var photos by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundAction("返回选型", DotGlyph.LEFT, onClick = onBack)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                MirrorLayeredTitle(if(state.treatment==PhotoTreatment.FILM) "Film" else "Color", "Preview", tones.ink, tones.amber, compact=true)
            }
            MirrorActionButton(onClick = onNext, enabled = state.current != null && !state.busy) { Text("下一步 →") }
        }
        if(state.current==null) EmptyImport("一张照片，一种新的可能。", "支持 JPEG；RAW 可选快速读取或原始解码。", onImport)
        else {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                SwipePhotoPreview(state, workspace, compactHeight = (maxHeight - if(state.photos.size>1) 68.dp else 0.dp).coerceAtLeast(64.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if(state.current?.rawWorkingFile!=null)"RAW 10bit · 长按对比"else"长按对比原图", Modifier.weight(1f), color=tones.secondaryInk, fontSize=11.sp)
                MirrorTextAction("${if(state.filmBatch?.mode==FilmBatchMode.FIRST_PHOTO)"整批联动"else"逐张编辑"} · ${state.photos.size} 张",
                    {options=true},enabled=!state.busy)
            }
            MirrorEditorDock(state,workspace,tool,{tool=it},onChooseLut,{options=true})
        }
    }
    if(options && state.current!=null) MirrorDialog("批次与输出",onDismiss={options=false}) {
        state.current?.rawNotice?.let {Text(it,fontSize=12.sp,color=tones.secondaryInk)}
        state.filmBatch?.let { batch ->
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                MirrorChoice(batch.mode==FilmBatchMode.INDIVIDUAL,{workspace.filmMode(FilmBatchMode.INDIVIDUAL)},enabled=!state.busy,label={Text("逐张独立")})
                MirrorChoice(batch.mode==FilmBatchMode.FIRST_PHOTO,{workspace.filmMode(FilmBatchMode.FIRST_PHOTO)},enabled=!state.busy,label={Text("整批联动")})
            }
        }
        Text(if(state.filmBatch?.mode==FilmBatchMode.FIRST_PHOTO)"整批联动已开启，微调会应用到本批所有照片。"else"逐张保存微调，当前照片的调整不会影响其他照片。",
            fontSize=12.sp,color=tones.secondaryInk)
        MirrorTextAction("管理本批照片",{options=false;photos=true},enabled=!state.busy)
        OutputControls(state,workspace)
    }
    if(photos && state.current!=null) MirrorDialog("本批照片",onDismiss={photos=false}) {
        PhotoStrip(state,workspace)
        MirrorActionButton(onClick={photos=false;onImport()},enabled=!state.busy){Text("继续导入")}
    }
}

/** Each page renders its own recipe; only a completed user swipe changes selection. */
@Composable
internal fun SwipePhotoPreview(state: WorkspaceState, workspace: WorkspaceViewModel, frame: Boolean = false,
    original: Boolean = false, compactHeight: Dp? = null) {
    if (state.photos.isEmpty()) return
    val selected = state.photos.indexOfFirst { it.id == state.selected }.coerceAtLeast(0)
    val pager = rememberPagerState(initialPage = selected, pageCount = { state.photos.size })
    val currentState by rememberUpdatedState(state)
    var userDrag by remember { mutableStateOf(false) }
    LaunchedEffect(state.selected, state.photos.map { it.id }) {
        if (!pager.isScrollInProgress) pager.scrollToPage(selected.coerceAtMost(state.photos.lastIndex))
    }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) userDrag = true }
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage to pager.isScrollInProgress }.collect { (page, scrolling) ->
            if (!scrolling && userDrag) {
                userDrag = false
                currentState.photos.getOrNull(page)?.let { if (!currentState.busy) workspace.select(it.id) }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalPager(pager, userScrollEnabled = !state.busy && state.photos.size > 1,
            key = { state.photos.getOrNull(it)?.id?.value ?: "removed:$it" }, beyondViewportPageCount = 0) { page ->
            state.photos.getOrNull(page)?.let { photo ->
                EditedPreview(state.copy(selected = photo.id), workspace, frame, original, compactHeight = compactHeight,compareOnHold=true)
            }
        }
        if (state.photos.size > 1) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundAction("上一张照片", DotGlyph.LEFT, enabled = !state.busy && selected > 0,
                onClick = { state.photos.getOrNull(selected - 1)?.let { workspace.select(it.id) } })
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${selected + 1} / ${state.photos.size} · 左右滑动", style = MaterialTheme.typography.labelMedium)
                Text(state.current?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = LocalFilmMaterials.current.secondaryInk)
            }
            RoundAction("下一张照片", DotGlyph.RIGHT, enabled = !state.busy && selected < state.photos.lastIndex,
                onClick = { state.photos.getOrNull(selected + 1)?.let { workspace.select(it.id) } })
        }
    }
}

@Composable
private fun PreviewPhoto(image: Bitmap, name: String, filter: (() -> ColorFilter?)?) {
    val picture = remember(image) { image.asImageBitmap() }
    Image(picture, name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, colorFilter = filter?.invoke())
}

@Composable
internal fun EditedPreview(state: WorkspaceState, workspace: WorkspaceViewModel, frame: Boolean = false,
    original: Boolean = false, colourFilter: (() -> ColorFilter?)? = null, onReady: ((Bitmap) -> Unit)? = null, compactHeight: Dp? = null,
    compareOnHold: Boolean = false, matte: Color? = null, rotatePhotoForDevelopment: Boolean = false) {
    val source = state.current ?: return
    var held by remember(source.id) { mutableStateOf(false) }
    var originalBitmap by remember(source.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(source.id,compareOnHold) {
        if(compareOnHold)try {
            originalBitmap=workspace.displayPreviews.load(listOf("compare-original",source.id),keepLoading=false) {
                MirrorPreview(workspace.processor.preview(source,PhotoRecipe.Original,
                    ProcessingCatalogue(emptyList(),emptyList(),emptyList()),longEdge=960))
            }.image
        } catch(error:CancellationException) { throw error }
        catch(_:Exception) {} catch(_:OutOfMemoryError) {}
    }
    val recipe = if (original) PhotoRecipe.Original else runCatching { workspace.photoRecipe(state, source.id) }.getOrNull()
    // The bitmap preview has no JPEG encoding stage. Quality belongs to the export
    // snapshot, and must not invalidate identical composition pixels while editing.
    val options = state.exportOptions.copy(jpeg = state.output.copy(compressionQuality = 100))
    val frameNumber = state.photos.indexOfFirst { it.id == source.id } + 1
    val filmOutputSize = if (recipe is PhotoRecipe.Film)
        FrameLayouts.forOutput(state.output.contentSize(source.size), state.frame, stockArtwork = true).photoSize
    else null
    val previewKey = listOf("editor", source.id, recipe, if (frame) options else null, if (frame) frameNumber else null, filmOutputSize)
    var bitmap by remember(source.id, frame) { mutableStateOf(workspace.displayPreviews.peek(previewKey)?.image) }
    var displayedKey by remember(source.id, frame) { mutableStateOf<Any?>(if(bitmap != null) previewKey else null) }
    var problem by remember(source.id, frame) { mutableStateOf<String?>(null) }
    var loading by remember(source.id, frame) { mutableStateOf(true) }
    var retry by rememberSaveable(source.id.value, frame) { mutableIntStateOf(0) }
    LaunchedEffect(source.id, recipe, if (frame) state.frame else null, if (frame) state.output.dimensionPercent else null,
        if (frame) state.output.format else null, filmOutputSize, state.luts, retry) {
        loading = workspace.displayPreviews.peek(previewKey) == null; problem = null
        try {
            // Coalesce slider movement before starting another full-resolution film render.
            if (loading && bitmap != null && filmOutputSize != null) delay(75)
            val frozenRecipe = recipe ?: error("照片配方不可用")
            val result = workspace.displayPreviews.load(previewKey, keepLoading = false) {
                val catalogue = ProcessingCatalogue(state.luts, state.filmPresets, emptyList())
                MirrorPreview(if (frame) workspace.processor.previewExport(source, frozenRecipe, catalogue, options, longEdge = 960,
                    frameNumber = frameNumber, matchFilmOutput = true)
                    else workspace.processor.preview(source, frozenRecipe, catalogue, longEdge = 960, filmOutputSize = filmOutputSize))
            }.image
            bitmap = result; displayedKey = previewKey; onReady?.invoke(result)
        } catch (error: CancellationException) { throw error }
        catch (error: Exception) { bitmap = null; problem = error.message ?: "预览暂不可用" }
        catch (_: OutOfMemoryError) { bitmap = null; problem = "预览内存不足，可稍后重试" }
        finally { loading = false }
    }
    val ratio = if (frame) runCatching { workspace.exportLayout(source.id).canvas.let { it.width.toFloat() / it.height } }.getOrDefault(1f)
        else source.size.width.toFloat() / source.size.height
    BoxWithConstraints(Modifier.fillMaxWidth().let { if(compactHeight!=null)it.height(compactHeight)else it },
        contentAlignment=Alignment.Center) {
    val displayRatio=if(rotatePhotoForDevelopment)1f/ratio else ratio
    val photoWidth=if(compactHeight!=null)minOf(maxWidth,compactHeight*displayRatio)else maxWidth
    val previewModifier=Modifier.size(photoWidth,photoWidth/displayRatio)
    Box(previewModifier.background(matte ?: Color.Transparent).then(if(compareOnHold)Modifier.pointerInput(source.id) {
        awaitEachGesture {
            val down=awaitFirstDown(requireUnconsumed=false)
            val longPress=awaitLongPressOrCancellation(down.id)
            if(longPress!=null) {
                held=true
                longPress.consume()
                try {
                    do {
                        val event=awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while(event.changes.any { it.pressed })
                } finally { held=false }
            }
        }
    } else Modifier),
        contentAlignment = Alignment.Center) {
        androidx.compose.animation.Crossfade(targetState=if(held)originalBitmap else bitmap,
            modifier=Modifier.fillMaxSize(),animationSpec=tween(if(LocalMirrorReducedMotion.current || held)0 else 180),
            label="edited-photo-proof") { shown -> shown?.let { image ->
            val filter = if (held) null else colourFilter
            if (rotatePhotoForDevelopment) QuarterTurnViewport(clockwise = false, modifier = Modifier.fillMaxSize()) {
                PreviewPhoto(image, source.name, filter)
            } else PreviewPhoto(image, source.name, filter)
        }
        }
        if(held && originalBitmap==null)CircularProgressIndicator(Modifier.size(24.dp))
        if(held)Text("原图",Modifier.align(Alignment.TopStart).padding(8.dp).background(Color.Black.copy(.55f),RoundedCornerShape(10.dp))
            .padding(horizontal=10.dp,vertical=5.dp),color=Color.White,fontSize=11.sp)
        if (loading && !held) CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
        if (!held && displayedKey != previewKey && problem == null) Text("正在更新预览…",
            Modifier.align(Alignment.BottomCenter).padding(10.dp).background(Color.Black.copy(.65f),RoundedCornerShape(12.dp))
                .padding(horizontal=12.dp,vertical=6.dp), color=Color.White,fontSize=11.sp)
        if (problem != null && !held) Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(problem.orEmpty(), color = MaterialTheme.colorScheme.error)
            MirrorTextAction("重新加载预览", { retry++ })
        }
    }
    }
}

@Composable
internal fun PhotoStrip(state: WorkspaceState, workspace: WorkspaceViewModel) {
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val reduced = LocalMirrorReducedMotion.current
    LaunchedEffect(state.selected, state.photos.map { it.id }) {
        val index = state.photos.indexOfFirst { it.id == state.selected }
        if (index >= 0) { if (reduced) list.scrollToItem(index) else list.animateScrollToItem(index) }
    }
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(state.photos, key = { it.id.value }) { photo ->
            MirrorChoice(state.selected == photo.id, { workspace.select(photo.id) }, enabled = !state.busy,
                label = { Text(photo.name, maxLines = 1) })
        }
    }
    PhotoManagementActions(state,workspace)
}

@Composable
private fun FilmControls(state: WorkspaceState, workspace: WorkspaceViewModel, onChooseFilm: () -> Unit) {
    val batch = state.filmBatch ?: return
    val parameters = state.selected?.let { id -> runCatching { batch.effectiveParameters(id) }.getOrNull() } ?: return
    val film = state.filmPresets.firstOrNull { it.id == parameters.presetId }
    MirrorControlSection("胶片配方") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            film?.let { FilmCartridge(it, Modifier.size(width = 42.dp, height = 64.dp)) }
            Text(film?.name ?: "选择胶卷", Modifier.weight(1f), fontFamily = MirrorFonts.Editorial, fontSize = 23.sp, lineHeight = 28.sp)
        }
        MirrorTextAction("更换胶卷 →", onChooseFilm, enabled = !state.busy)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MirrorChoice(batch.mode == FilmBatchMode.INDIVIDUAL, { workspace.filmMode(FilmBatchMode.INDIVIDUAL) }, enabled = !state.busy, label = { Text("逐张独立") })
            MirrorChoice(batch.mode == FilmBatchMode.FIRST_PHOTO, { workspace.filmMode(FilmBatchMode.FIRST_PHOTO) }, enabled = !state.busy, label = { Text("继承首张") })
        }
        if (batch.mode == FilmBatchMode.FIRST_PHOTO) Text("整批继承基准照片：${state.photos.firstOrNull { it.id == batch.referenceId }?.name ?: "照片缺失"}",
            style = MaterialTheme.typography.bodySmall, color = LocalFilmMaterials.current.secondaryInk)
    }
    Spacer(Modifier.height(16.dp))
    MirrorFilmFineTuning(parameters, !state.busy, workspace::updateFilm)
    Spacer(Modifier.height(16.dp))
    MirrorControlSection("光影质感") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Halation 光晕", Modifier.weight(1f))
            MirrorToggle(parameters.halationEnabled, "Halation 光晕", !state.busy) { workspace.updateFilm(parameters.copy(halationEnabled = it)) }
        }
        Text("黑柔")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            DiffusionGrade.entries.forEach { grade -> MirrorChoice(parameters.diffusion == grade,
                { workspace.updateFilm(parameters.copy(diffusion = grade)) }, enabled = !state.busy,
                label = { Text(when (grade) { DiffusionGrade.OFF -> "关闭"; DiffusionGrade.EIGHTH -> "1/8";
                    DiffusionGrade.QUARTER -> "1/4"; DiffusionGrade.HALF -> "1/2" }) }) }
        }
    }
}

@Composable
private fun LutControls(state: WorkspaceState, workspace: WorkspaceViewModel, onChooseLut: (Boolean) -> Unit) {
    val recipe = state.lutRecipe
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        for (second in listOf(false, true)) {
            val slot = if (second) recipe.second else recipe.first
            MirrorControlSection("LUT ${if (second) 2 else 1}", if (second) "在第一款效果之后叠加" else "先应用这一款效果") {
                val name = state.luts.firstOrNull { it.id == slot.id }?.name
                if (name != null) Text(name, fontFamily = lutNameFont(name), fontSize = 26.sp, lineHeight = 32.sp)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MirrorChoice(false, { onChooseLut(second) }, enabled = !state.busy, label = { Text(if (slot.id == null) "添加 LUT →" else "更换 LUT →") })
                if (slot.id != null) MirrorChoice(false, enabled = !state.busy, onClick = {
                    workspace.updateLut(if (second) recipe.copy(second = LutSlot()) else recipe.copy(first = LutSlot()))
                }, label = { Text("移除") })
                }
                if (slot.id == null) Text("选择后可独立调整强度。", color = LocalFilmMaterials.current.secondaryInk,
                    style = MaterialTheme.typography.bodySmall)
                else ParameterSlider("强度", "${(slot.strength * 100).roundToInt()}%", slot.strength, 0f..1f,
                    !state.busy) { strength -> workspace.updateLut(if (second)
                        recipe.copy(second = slot.copy(strength = strength)) else recipe.copy(first = slot.copy(strength = strength))) }
            }
        }
        MirrorControlSection("合成", "LUT 1 → LUT 2，再添加颗粒与抖动。") {
        MirrorTextAction("交换两槽顺序 ↔", { workspace.updateLut(recipe.copy(first = recipe.second, second = recipe.first)) },
            enabled = !state.busy && (recipe.first.id != null || recipe.second.id != null))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("颗粒效果", Modifier.weight(1f))
            MirrorToggle(recipe.grainEnabled, "颗粒效果", !state.busy) { workspace.updateLut(recipe.copy(grainEnabled = it)) }
        }
        ParameterSlider("颗粒强度", "${(recipe.grain * 100).roundToInt()}%", recipe.grain, 0f..1f, !state.busy && recipe.grainEnabled) {
            workspace.updateLut(recipe.copy(grain = it))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("减少色彩断层")
                Text("Bayer 4×4 抖动 · 在 8 位量化前加入细微扰动", style = MaterialTheme.typography.bodySmall,
                    color = LocalFilmMaterials.current.secondaryInk)
            }
            MirrorToggle(recipe.ditheringEnabled, "减少色彩断层", !state.busy) { workspace.updateLut(recipe.copy(ditheringEnabled = it)) }
        }
        }
    }
}

@Composable
internal fun OutputControls(state: WorkspaceState, workspace: WorkspaceViewModel, showFormat: Boolean = false) {
    if (showFormat || state.output.format == ExportFormat.PNG) {
        MirrorControlSection("图片格式", "PNG 透明底用于「胶片暗盒」「记忆票根」；其他画框保留自身底色。") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (format in ExportFormat.entries) {
                    MirrorChoice(state.output.format == format,
                        { workspace.output(state.output.copy(format = format)) },
                        Modifier.weight(1f), enabled = !state.busy, label = { Text(format.title) })
                }
            }
            if (state.output.format == ExportFormat.PNG) Text("PNG 无损保存颗粒，文件可能很大。无需透明底时建议使用 JPEG。",
                style = MaterialTheme.typography.bodySmall, color = LocalFilmMaterials.current.secondaryInk)
        }
    }
    MirrorControlSection("输出尺寸", "尺寸决定像素数量；JPEG 压缩质量决定文件的精细度。") {
        val cartridge = state.frame.preset == FramePreset.FILM
        ParameterSlider(if (cartridge) "暗盒成片尺寸" else "照片尺寸", "${state.output.dimensionPercent}%", state.output.dimensionPercent.toFloat(), 1f..100f,
            !state.busy, steps = 98) { workspace.output(state.output.copy(dimensionPercent = it.roundToInt())) }
        ParameterSlider("JPEG 压缩质量", "${state.output.compressionQuality}", state.output.compressionQuality.toFloat(), 1f..100f,
            !state.busy && state.output.format == ExportFormat.JPEG, steps = 98) {
            workspace.output(state.output.copy(compressionQuality = it.roundToInt()))
        }
        if (state.output.format != ExportFormat.JPEG || state.output.compressionQuality > JpegOutput.DEFAULT_QUALITY) {
            MirrorTextAction("节省空间 · 使用 JPEG ${JpegOutput.DEFAULT_QUALITY}", {
                workspace.output(state.output.copy(format = ExportFormat.JPEG, compressionQuality = JpegOutput.DEFAULT_QUALITY))
            }, enabled = !state.busy)
        }
        state.current?.let { photo ->
            val layout = workspace.exportLayout(photo.id)
            val size = layout.photoSize
            val canvas = layout.canvas
            if (cartridge) Text("暗盒和留白计入总像素，照片等比缩小。", style = MaterialTheme.typography.bodySmall)
            Text("照片区域 ${size.width} × ${size.height}", style = MaterialTheme.typography.bodySmall,
                color = LocalFilmMaterials.current.secondaryInk)
            Text("最终画布 ${canvas.width} × ${canvas.height}", style = MaterialTheme.typography.bodySmall,
                color = LocalFilmMaterials.current.secondaryInk)
        }
    }
}

@Composable
private fun ParameterSlider(title: String, valueLabel: String, value: Float, range: ClosedFloatingPointRange<Float>,
    enabled: Boolean, steps: Int = 0, onValue: (Float) -> Unit) {
    MirrorParameterSlider(title, valueLabel, value, range, enabled, steps, onValue = onValue)
}

@Composable
internal fun FilmReveal(state: WorkspaceState, workspace: WorkspaceViewModel, onFinish: () -> Unit) {
    var ready by remember(state.current?.id) { mutableStateOf(false) }
    var label by remember { mutableStateOf("准备显影预览") }
    val progress = remember { Animatable(0f) }
    val reduced = LocalMirrorReducedMotion.current
    val film = state.selected?.let { id -> runCatching { workspace.filmPlan(state, id).preset }.getOrNull() }
    val negative = film?.positive == false
    val finish by rememberUpdatedState(onFinish)
    LaunchedEffect(ready) {
        if (ready) {
            label = "显影"; delay(if (reduced) 0 else 650)
            label = if (negative) "反转 · 让色彩显现" else "色彩显现"
            progress.animateTo(1f, tween(if (reduced) 0 else 1600, easing = MirrorEase))
            delay(if (reduced) 0 else 600); finish()
        }
    }
    // Only the photo and camera translation observe progress.
    val revealFilter: () -> ColorFilter? = {
        val p = if (negative) progress.value else 1f
        if (p >= 1f) null else {
            val a = 2f * p - 1f
            val b = (1f - p) * 255f
            ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
                a, 0f, 0f, 0f, b, 0f, a, 0f, 0f, b, 0f, 0f, a, 0f, b, 0f, 0f, 0f, 1f, 0f)))
        }
    }
    Box(Modifier.fillMaxSize()) {
        DevelopmentCamera(state, workspace, revealFilter, { progress.value }, onReady = { ready = true })
        MirrorTextAction("跳过",onFinish,Modifier.align(Alignment.TopEnd).padding(top=8.dp,end=12.dp))
        Column(Modifier.align(Alignment.BottomCenter).padding(horizontal=20.dp,vertical=16.dp),
            horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(5.dp)) {
            Text("$label · ${film?.editorName().orEmpty()}",fontFamily=MirrorFonts.Body,
                style=MaterialTheme.typography.bodySmall,color=LocalFilmMaterials.current.secondaryInk,
                maxLines=1,overflow=TextOverflow.Ellipsis)
            if(state.photos.size>1)Text("本批 ${state.photos.size} 张",style=MaterialTheme.typography.labelSmall,
                color=LocalFilmMaterials.current.secondaryInk)
        }
    }
}

@Composable
internal fun MirrorFrames(state: WorkspaceState, workspace: WorkspaceViewModel, onImport: () -> Unit,
    onBack: (() -> Unit)? = null) {
    val transitionDuration = if (LocalMirrorReducedMotion.current) 0 else 320
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var frameTab by rememberSaveable { mutableStateOf("frame") }
    LaunchedEffect(Unit) { if (frameTab !in setOf("frame", "output")) frameTab = "frame" }
    var framePanel by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(state.current?.id) { if(state.current==null)framePanel=null }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) try {
            context.contentResolver.takePersistableUriPermission(uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            workspace.destination(ExportDestination.Folder(uri))
        } catch (_: SecurityException) { workspace.notice("文件夹权限未保留，请重新选择") }
    }
    val art = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try { val key = workspace.processor.importFrameImage(uri); workspace.updateFrame(state.frame.copy(imageKey = key)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { workspace.notice(e.message ?: "装饰图未导入") }
        }
    }
    var fontTarget by rememberSaveable { mutableStateOf("signature") }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val key = workspace.processor.importFrameFont(uri)
                val frame = state.frame
                workspace.updateFrame(when (fontTarget) { "title" -> frame.copy(titleFontKey = key)
                    "subtitle" -> frame.copy(subtitleFontKey = key); "footer" -> frame.copy(footerFontKey = key)
                    else -> frame.copy(signatureFontKey = key) })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { workspace.notice(e.message ?: "字体未导入") }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            onBack?.let { RoundAction("返回预览", DotGlyph.LEFT, onClick = it) }
            Column(Modifier.weight(1f).padding(start = if (onBack != null) 12.dp else 0.dp)) {
                MirrorLayeredTitle("Frame","Signature",LocalFilmMaterials.current.ink,LocalFilmMaterials.current.amber,compact=true)
            }
            RoundAction("导入照片", DotGlyph.PLUS, onClick = { if (!state.busy) onImport() })
        }
        // Keep the outgoing snapshot alive until the transition finishes. The last photo
        // is retired from the pending queue before the saved screen is presented.
        AnimatedContent(targetState = state, modifier = Modifier.weight(1f).fillMaxWidth(),
            contentKey = { when {
                it.current != null -> "editing"
                it.exporting -> "finishing"
                it.exported.isNotEmpty() -> "saved"
                else -> "empty"
            } },
            transitionSpec = {
                ((fadeIn(tween(transitionDuration)) + slideInVertically(tween(transitionDuration, easing = MirrorEase)) { it / 24 }) togetherWith
                    (fadeOut(tween(transitionDuration)) + slideOutVertically(tween(transitionDuration, easing = MirrorEase)) { -it / 32 })).using(null)
            }, label = "export-completion") { sceneState ->
        val state = sceneState
        Column(Modifier.fillMaxSize()) {
        if (state.current == null) Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.exported.isNotEmpty() && !state.exporting)
                EmptyImport("已保存 ${state.exported.size} 张照片。", "已完成的照片已移出待处理列表，可在导出记录中查看。", onImport)
            else if (state.exporting)
                Text("照片已保存，正在整理导出记录…",Modifier.align(Alignment.Center).padding(24.dp))
            else EmptyImport("给照片一个归属。", "导入照片后选择画框与签名。", onImport)
        }
        else {
        FrameEditingContent(state, workspace, frameTab, { frameTab = it }, { framePanel = it },
            { folder.launch(null) }, Modifier.weight(1f))
        }
        if (state.current != null) MirrorButton(enabled = !state.busy, onClick = { workspace.export() },
            modifier = Modifier.fillMaxWidth().padding(20.dp).height(56.dp), shape = RoundedCornerShape(28.dp)) {
            Text(if (state.exporting) "保存中…" else "导出本批 · ${state.photos.size} 张")
        }
        }
        }
    }
    if (framePanel != null && state.current != null) MirrorEditingSheet(
        if(framePanel=="text")"文字与字体"else"构图与信息",onDismiss={framePanel=null}) {
            if (framePanel == "text") MirrorFrameTextEditor(state, workspace, onFont = { target ->
                fontTarget = target; fontPicker.launch(arrayOf("*/*"))
            }) else {
                // Preview belongs to the fixed header, not the scrolling controls: colour changes stay visible.
                BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight(.30f),contentAlignment=Alignment.Center) {
                    EditedPreview(state,workspace,frame=true,compactHeight=maxHeight)
                }
                Spacer(Modifier.height(12.dp))
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(bottom = 24.dp)) {
                item { MirrorFrameDetails(state, workspace, textControls = false,
                    onFont = { target -> fontTarget = target; fontPicker.launch(arrayOf("*/*")) },
                    onArt = { art.launch(arrayOf("image/*")) }) }
                item { if (state.photos.size > 1) PhotoStrip(state, workspace) else PhotoManagementActions(state, workspace) }
            }
            }
    }
}

@Composable
private fun FrameEditingContent(state: WorkspaceState, workspace: WorkspaceViewModel, tab: String,
    onTab: (String) -> Unit, onPanel: (String) -> Unit, onFolder: () -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth > maxHeight
        val preview: @Composable (Modifier) -> Unit = { area ->
            Column(area.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    SwipePhotoPreview(state, workspace, frame = true,
                        compactHeight = (maxHeight-if(state.photos.size>1)68.dp else 0.dp).coerceAtLeast(64.dp))
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(state.frame.preset.title, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text("本批 ${state.photos.size} 张", style = MaterialTheme.typography.labelMedium,
                        color = LocalFilmMaterials.current.secondaryInk)
                }
            }
        }
        if(state.exporting)preview(Modifier.fillMaxSize())
        else if (wide) Row(Modifier.fillMaxSize()) {
            preview(Modifier.weight(1.4f).fillMaxHeight())
            FrameFinishingControls(state, workspace, tab, onTab, onPanel, onFolder, Modifier.weight(1f).fillMaxHeight())
        } else Column(Modifier.fillMaxSize()) {
            preview(Modifier.weight(1f))
            FrameFinishingControls(state, workspace, tab, onTab, onPanel, onFolder,
                Modifier.fillMaxWidth().height(250.dp))
        }
    }
}

@Composable
private fun FrameFinishingControls(state: WorkspaceState, workspace: WorkspaceViewModel, tab: String,
    onTab: (String) -> Unit, onPanel: (String) -> Unit, onFolder: () -> Unit, modifier: Modifier) {
    val presets = FramePreset.entries.filter { it != FramePreset.STOCK_FILM || state.treatment == PhotoTreatment.FILM }
    val controls = if (tab == "output") modifier else modifier.verticalScroll(rememberScrollState())
    Column(controls, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((key, label) in listOf("frame" to "边框水印", "output" to "导出设置"))
                MirrorChoice(tab == key, { onTab(key) }, Modifier.weight(1f), label = { Text(label, fontSize = 13.sp) })
        }
        if (tab != "output") {
            if(state.frame.preset==FramePreset.STOCK_FILM) Row(Modifier.fillMaxWidth().padding(horizontal=20.dp)) {
                EditorTextTab("135 · 齿孔",!state.frame.roll120,{workspace.updateFrame(state.frame.copy(roll120=false))},Modifier.weight(1f),!state.busy)
                EditorTextTab("120 · 细边",state.frame.roll120,{workspace.updateFrame(state.frame.copy(roll120=true))},Modifier.weight(1f),!state.busy)
            }
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(presets, key = { it.name }) { preset -> FrameSample(preset, state, workspace, Modifier.width(108.dp)) }
            }
            Row(Modifier.padding(horizontal = 20.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MirrorChoice(false, { onPanel("text") }, Modifier.weight(1f),
                    enabled = !state.busy && state.frame.preset !in setOf(FramePreset.NONE, FramePreset.STOCK_FILM),
                    label = { Text("文字与字体", fontSize = 13.sp) })
                MirrorChoice(false, { onPanel("layout") }, Modifier.weight(1f), enabled = !state.busy,
                    label = { Text("构图与信息", fontSize = 13.sp) })
            }
        } else LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { OutputControls(state, workspace, showFormat = true) }
            item { MirrorControlSection("保存位置") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MirrorChoice(state.destination is ExportDestination.Gallery, { workspace.destination(ExportDestination.Gallery) },
                        enabled = !state.busy, label = { Text("相册") })
                    MirrorChoice(state.destination is ExportDestination.Folder, onFolder, enabled = !state.busy,
                        label = { Text("选择文件夹 ↗") })
                }
            } }
            state.failures.forEach { failure -> item { Text("${failure.name}：${failure.reason}", color = MaterialTheme.colorScheme.error) } }
            if (!state.busy && state.failures.any { it.id != null }) item {
                MirrorActionButton(onClick = { workspace.export(retryOnly = true) }) { Text("重试失败照片") }
            }
        }
    }
}

@Composable
private fun FrameSample(preset: FramePreset, state: WorkspaceState, workspace: WorkspaceViewModel, modifier: Modifier = Modifier) {
    val source = state.current ?: return
    val choice = if (preset == FramePreset.STOCK_FILM && state.frame.preset != preset)
        state.frame.copy(preset = preset, ratio = FrameRatio.ORIGINAL, portrait = null) else state.frame.copy(preset = preset)
    val options = state.exportOptions.copy(frame = choice,
        jpeg = state.output.copy(compressionQuality = 100))
    // A preset thumbnail is independent of the currently selected preset and other photos' edits.
    val recipe = workspace.photoRecipe(state, source.id)
    val previewKey = listOf("frame", source.id, recipe, options)
    var thumbnail by remember(previewKey) { mutableStateOf(workspace.displayPreviews.peek(previewKey)?.image) }
    LaunchedEffect(previewKey) {
        try {
            thumbnail = workspace.displayPreviews.load(previewKey) { MirrorPreview(workspace.processor.previewExport(source, recipe,
                ProcessingCatalogue(state.luts, state.filmPresets, emptyList()),
                options, longEdge = 192)) }.image
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Keep labelled selectable placeholder; main preview shows the error. */ }
    }
    val tones = LocalFilmMaterials.current
    val selected = state.frame.preset == preset
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.clip(shape).background(tones.paperHighlight)
        .border(if (selected) 2.dp else 1.dp, if (selected) tones.amber else tones.rim.copy(.5f), shape)
        .selectable(selected, enabled = !state.busy, role = Role.RadioButton) { workspace.updateFrame(choice) },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.45f), contentAlignment = Alignment.Center) {
            thumbnail?.let { Image(it.asImageBitmap(), preset.title, Modifier.fillMaxSize().padding(4.dp), contentScale = ContentScale.Fit) }
                ?: DotIcon(DotGlyph.FRAME)
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(preset.title, Modifier.weight(1f), fontFamily = MirrorFonts.ChineseEditorial, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (selected) Text("✓", color = tones.amber, fontSize = 12.sp)
        }
    }
}
