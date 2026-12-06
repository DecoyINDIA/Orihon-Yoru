package com.orihon.yoru.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.net.toUri
import com.orihon.yoru.BuildConfig
import com.orihon.yoru.R
import com.orihon.yoru.core.ClockSettings
import com.orihon.yoru.data.AppState
import com.orihon.yoru.data.WallpaperTarget
import com.orihon.yoru.data.YoruRepository
import com.orihon.yoru.data.YoruScene
import com.orihon.yoru.platform.WallpaperActions
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Destination(@StringRes val label: Int, @DrawableRes val icon: Int) {
    Tonight(R.string.tonight, R.drawable.nav_today),
    Collection(R.string.collection, R.drawable.nav_year_book),
    Settings(R.string.settings, R.drawable.nav_settings),
}
private enum class Information {
    About, Privacy, Licenses, Support, Fraunces, Instrument, SoftwareNotices, PrivacyPolicy, Doto, IbmPlexMono, BarlowCondensed,
}
private enum class Glyph { Fold, Bookmark, Back, Close, Arrow, Search, Down }

@Composable
fun YoruApp(repository: YoruRepository, motionEnabled: Boolean, today: LocalDate = LocalDate.now()) {
    val state by repository.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val supportsLiveRotation = WallpaperActions.supportsLiveRotation
    val focusManager = LocalFocusManager.current
    val destinationState = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var destination by rememberSaveable { mutableStateOf(Destination.Tonight) }
    var detailId by rememberSaveable { mutableStateOf<Int?>(null) }
    var applyId by rememberSaveable { mutableStateOf<Int?>(null) }
    var applyDaily by rememberSaveable { mutableStateOf(false) }
    var applyError by remember { mutableStateOf(false) }
    var information by rememberSaveable { mutableStateOf<Information?>(null) }
    var overlayError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var wallpaperFeedback by rememberSaveable { mutableStateOf<WallpaperTarget?>(null) }
    var wallpaperFeedbackPending by rememberSaveable { mutableStateOf(false) }
    var wallpaperFeedbackSequence by rememberSaveable { mutableLongStateOf(0L) }
    val feedbackTarget = wallpaperFeedback
    val feedbackPending = wallpaperFeedbackPending
    val feedbackSequence = wallpaperFeedbackSequence
    LaunchedEffect(feedbackSequence, feedbackTarget, feedbackPending) {
        if (feedbackTarget != null) {
            // A newer event cancels the older displayed/queued wallpaper status.
            // Only normal completion of this same event clears its saved feedback.
            val message = if (feedbackPending) R.string.wallpaper_live_queued else when (feedbackTarget) {
                WallpaperTarget.HOME -> R.string.wallpaper_set_home
                WallpaperTarget.LOCK -> R.string.wallpaper_set_lock
                WallpaperTarget.BOTH -> R.string.wallpaper_set_both
            }
            snackbar.showSnackbar(resources.getString(message))
            if (wallpaperFeedbackSequence == feedbackSequence && wallpaperFeedback == feedbackTarget) {
                wallpaperFeedback = null
            }
        }
    }

    fun showFailure(@StringRes message: Int) {
        val text = resources.getString(message)
        if (detailId != null || information != null) overlayError = text
        else scope.launch { snackbar.showSnackbar(text) }
    }

    fun operation(action: suspend () -> Result<Unit>, success: (() -> Unit)? = null, failure: (() -> Unit)? = null) {
        if (busy) return
        scope.launch {
            busy = true
            try {
                val result = action()
                if (result.isSuccess) success?.invoke()
                else if (failure != null) failure()
                else showFailure(R.string.operation_failed)
            } finally {
                busy = false
            }
        }
    }

    fun openLink(@StringRes resource: Int) {
        val opened = runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, resources.getString(resource).toUri()))
        }.isSuccess
        if (!opened) showFailure(R.string.external_link_unavailable)
    }

    // Every installed artwork is discoverable on every date. The legacy
    // catalogue's February-only restriction is superseded by the 730-artwork edition.
    val visibleScenes = state.scenes.filter { it.available }
    val current = state.currentScene?.takeIf { it.available }
        ?: visibleScenes.firstOrNull()

    Surface(Modifier.fillMaxSize(), color = Night) {
        if (state.loading) {
            Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Text(stringResource(R.string.app_wordmark), style = MaterialTheme.typography.headlineLarge)
                    LinearProgressIndicator(Modifier.width(120.dp), color = Lamplight, trackColor = PaperShadow)
                    Text(stringResource(R.string.loading_collection), style = MaterialTheme.typography.bodySmall, color = QuietText)
                }
            }
        } else if (!state.welcomed && !state.stateCorrupt) {
            Box(Modifier.fillMaxSize()) {
                Welcome(current, busy, canEnableRotation = supportsLiveRotation) { rotate ->
                    operation(action = {
                        val welcomed = repository.markWelcomed()
                        if (welcomed.isSuccess && rotate) repository.setRotationEnabled(true) else welcomed
                    })
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding())
            }
        } else {
            Scaffold(
                containerColor = Night,
                contentColor = PaperEdge,
                bottomBar = {
                    Column {
                        // Reserve the actual feedback height in Scaffold's content
                        // padding instead of overlaying Tonight's primary controls.
                        SnackbarHost(snackbar, Modifier.fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                            .testTag("feedback_host"))
                        Column(Modifier.fillMaxWidth().paper(PaperStock, PaperLevel.STOCK, grain = false)
                            .navigationBarsPadding()) {
                            HorizontalDivider(color = PaperInk.copy(alpha = .2f))
                            BottomTabs(destination) { focusManager.clearFocus(); destination = it }
                        }
                    }
                },
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).paper(PaperStock, PaperLevel.STOCK)) {
                    if (state.stateCorrupt) {
                        RecoveryNotice { information = Information.Support }
                    } else if (state.lastError != null) {
                        Text(state.lastError.orEmpty(),
                            Modifier.fillMaxWidth().background(PaperShadow).padding(horizontal = 24.dp, vertical = 12.dp),
                            color = Lamplight, style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.liveApplyPending && !state.stateCorrupt) {
                        Text(stringResource(if (state.lastError == null) R.string.live_apply_pending
                            else R.string.live_apply_pending_waiting),
                            Modifier.fillMaxWidth().background(PaperShadow)
                                .padding(horizontal = 24.dp, vertical = 12.dp)
                                .testTag("live_apply_pending")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            color = PaperEdge, style = MaterialTheme.typography.bodySmall)
                    }
                    Crossfade(
                        targetState = destination,
                        animationSpec = tween(if (motionEnabled) 150 else 0),
                        label = "destination",
                        modifier = Modifier.weight(1f),
                    ) { screen ->
                        // Search, saved filters and scroll positions belong to their
                        // destination and survive a visit to Tonight or Settings.
                        destinationState.SaveableStateProvider(screen) {
                            when (screen) {
                                Destination.Tonight -> Tonight(
                                    scene = current, state = state, busy = busy, today = today,
                                    onPreview = { detailId = it },
                                    onFavorite = { operation({ repository.toggleFavorite(it) }) },
                                    onApply = {
                                        applyError = false
                                        applyId = it
                                        applyDaily = !state.stateCorrupt && state.currentScene?.id == it && !state.currentIsManual
                                    },
                                    onSettings = { destination = Destination.Settings },
                                )
                                Destination.Collection -> Collection(
                                    scenes = visibleScenes, favorites = state.favorites,
                                    onPreview = { detailId = it },
                                    onFavorite = { operation({ repository.toggleFavorite(it) }) },
                                    canFavorite = !busy && !state.stateCorrupt,
                                )
                                Destination.Settings -> Settings(
                                    state = state, busy = busy, supportsLiveRotation = supportsLiveRotation,
                                    scene = current, repository = repository,
                                    onClockFailure = { showFailure(R.string.clock_save_failed) },
                                    onRotation = { operation({ repository.setRotationEnabled(it) }) },
                                    onTarget = { operation({ repository.setTarget(it) }) },
                                    onBrowseCollection = { destination = Destination.Collection },
                                    onLivePicker = {
                                        if (!supportsLiveRotation) showFailure(R.string.live_requires_android14)
                                        else {
                                            val opened = runCatching { context.startActivity(WallpaperActions.livePickerIntent(context)) }.isSuccess
                                            if (!opened) showFailure(R.string.picker_unavailable)
                                        }
                                    },
                                    onInformation = { information = it },
                                    onPublisher = { openLink(R.string.publisher_url) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val detail = state.scenes.firstOrNull { it.id == detailId && it.available }
    if (detail != null) {
        SceneDetail(
            scene = detail, favorite = detail.id in state.favorites,
            canFavorite = !busy && !state.stateCorrupt,
            canApply = !busy,
            onClose = { detailId = null },
            onFavorite = { operation({ repository.toggleFavorite(detail.id) }) },
            onApply = { applyError = false; applyId = detail.id; applyDaily = false },
        )
    }
    val toApply = state.scenes.firstOrNull { it.id == applyId && it.available }
    if (toApply != null) {
        ApplyDialog(
            daily = applyDaily, initialTarget = state.target, busy = busy, failed = applyError,
            failureMessage = state.lastError,
            onDismiss = { if (!busy) applyId = null },
            onApply = { target ->
                applyError = false
                operation(action = {
                    if (applyDaily) {
                        val targetResult = if (target != state.target) repository.setTarget(target) else Result.success(Unit)
                        if (targetResult.isSuccess) repository.applyToday() else targetResult
                    } else repository.applyScene(toApply.id, target)
                }, success = {
                    applyId = null
                    detailId = null
                    // Queue acceptance precedes a real live-surface post. Read the
                    // completed operation's state, not the prior composed snapshot.
                    wallpaperFeedbackPending = applyDaily && repository.state.value.liveApplyPending
                    wallpaperFeedback = target
                    // Repeated applies to the same destination are distinct events.
                    wallpaperFeedbackSequence++
                }, failure = { applyError = true })
            },
        )
    }
    information?.let { page ->
        InformationDialog(page, onClose = { information = null }, onInformation = { information = it }, onOpenLink = ::openLink)
    }
    overlayError?.let { message ->
        AlertDialog(
            onDismissRequest = { overlayError = null },
            title = { Text(stringResource(R.string.action_error_title), style = MaterialTheme.typography.headlineSmall) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { overlayError = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.close))
                }
            },
            containerColor = PaperShadow,
        )
    }
}

@Composable
private fun Welcome(scene: YoruScene?, busy: Boolean, canEnableRotation: Boolean, onEnter: (Boolean) -> Unit) {
    var rotate by rememberSaveable { mutableStateOf(false) }
    ResponsiveArtworkColumn(
        modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 24.dp),
        maximumArtworkHeight = 300.dp,
        hasArtwork = scene != null,
        header = {
            Text(stringResource(R.string.app_wordmark), style = MaterialTheme.typography.labelLarge, color = Mist)
            Spacer(Modifier.height(22.dp))
        },
        artwork = {
            scene?.let { ArtworkImage(it, Modifier.fillMaxSize().clip(RoundedCornerShape(3.dp))) }
        },
        footer = {
            if (scene != null) Spacer(Modifier.height(24.dp))
            Text(stringResource(R.string.welcome_heading), style = MaterialTheme.typography.headlineLarge,
                textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.welcome_body), color = QuietText,
                style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.welcome_rotation), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                val rotationLabel = stringResource(R.string.welcome_rotation)
                Switch(checked = rotate && canEnableRotation, onCheckedChange = { rotate = it },
                    enabled = !busy && scene != null && canEnableRotation,
                    modifier = Modifier.semantics { contentDescription = rotationLabel })
            }
            Text(stringResource(if (canEnableRotation) R.string.welcome_later else R.string.welcome_static_setup),
                style = MaterialTheme.typography.bodySmall, color = QuietText)
            Spacer(Modifier.height(20.dp))
            PaperAction(onClick = { onEnter(rotate && canEnableRotation) }, enabled = !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("welcome_enter")) {
                Text(stringResource(R.string.welcome_enter))
            }
        },
    )
}

@Composable
private fun Tonight(
    scene: YoruScene?, state: AppState, busy: Boolean, today: LocalDate,
    onPreview: (Int) -> Unit, onFavorite: (Int) -> Unit, onApply: (Int) -> Unit, onSettings: () -> Unit,
) {
    ResponsiveArtworkColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
        maximumArtworkHeight = 600.dp,
        hasArtwork = scene != null,
        header = {
            Text(stringResource(R.string.app_wordmark), style = MaterialTheme.typography.titleSmall, color = Mist)
            Spacer(Modifier.height(8.dp))
            Text(today.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)),
                style = MaterialTheme.typography.bodySmall, color = QuietText)
            Spacer(Modifier.height(20.dp))
        },
        artwork = {
            if (scene != null) {
                val previewLabel = stringResource(R.string.open_artwork, scene.title)
                ArtworkImage(scene, Modifier.fillMaxSize().testTag("tonight_artwork")
                    .clip(RoundedCornerShape(3.dp))
                    .border(1.dp, PaperEdge.copy(alpha = .09f), RoundedCornerShape(3.dp))
                    .clickable(role = Role.Button, onClickLabel = previewLabel) { onPreview(scene.id) })
            }
        },
        footer = {
            if (scene != null) {
                Spacer(Modifier.height(20.dp))
                Text(scene.title, style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center, modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(5.dp))
                Text(scene.category, style = MaterialTheme.typography.bodySmall, color = QuietText,
                    textAlign = TextAlign.Center)
                Spacer(Modifier.height(18.dp))
                Row(Modifier.fillMaxWidth().testTag("tonight_actions"), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    PaperAction(onClick = { onApply(scene.id) }, enabled = !busy,
                        modifier = Modifier.weight(1f).heightIn(min = 50.dp).testTag("tonight_apply")) {
                        PaperIcon(R.drawable.paper_apply)
                        Text(stringResource(R.string.set_wallpaper))
                    }
                    FavoriteButton(scene, scene.id in state.favorites, !busy && !state.stateCorrupt,
                        onClick = { onFavorite(scene.id) })
                }
            } else {
                EmptyRoom(R.string.no_artwork_title, R.string.no_artwork_body)
            }
        },
        trailing = {
            if (scene != null) {
                PaperAction(onClick = onSettings, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    style = PaperActionStyle.LINK) {
                    Text(stringResource(if (state.autoRotation) R.string.daily_on else R.string.daily_off),
                        color = Mist, style = MaterialTheme.typography.bodySmall)
                    LineIcon(Glyph.Arrow, modifier = Modifier.size(16.dp), color = Mist)
                }
            }
            if (BuildConfig.DEBUG) {
                Text(stringResource(R.string.debug_production_count, state.scenes.count { it.available }),
                    style = MaterialTheme.typography.bodySmall, color = QuietText, textAlign = TextAlign.Center)
            }
        },
    )
}

@Composable
private fun Collection(
    scenes: List<YoruScene>, favorites: Set<Int>, onPreview: (Int) -> Unit,
    onFavorite: (Int) -> Unit, canFavorite: Boolean,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var savedOnly by rememberSaveable { mutableStateOf(false) }
    var categoryId by rememberSaveable { mutableStateOf<Int?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val categories = scenes.distinctBy { it.categoryId }.sortedBy { it.categoryId }
    val selectedCategory = categories.firstOrNull { it.categoryId == categoryId }
    val filtered = scenes.filter { scene ->
        (!savedOnly || scene.id in favorites) && (selectedCategory == null || scene.categoryId == selectedCategory.categoryId) &&
            (query.isBlank() || listOf(scene.title, scene.category, scene.subject, scene.setting).any { it.contains(query.trim(), ignoreCase = true) })
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(138.dp),
        modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
        contentPadding = PaddingValues(top = 20.dp, bottom = 24.dp),
    ) {
        item(key = "collection_controls", span = { GridItemSpan(maxLineSpan) }) {
            Column {
                Text(stringResource(R.string.collection_heading), style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(4.dp))
                Text(if (filtered.size == scenes.size) pluralStringResource(R.plurals.artwork_count, scenes.size, scenes.size)
                    else stringResource(R.string.collection_filtered_count, filtered.size, scenes.size),
                    color = QuietText, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("collection_count").semantics { liveRegion = LiveRegionMode.Polite })
                Spacer(Modifier.height(20.dp))
                OutlinedTextField(
                    value = query, onValueChange = { query = it },
                    label = { Text(stringResource(R.string.search_artworks)) },
                    leadingIcon = { LineIcon(Glyph.Search) },
                    trailingIcon = if (query.isNotEmpty()) ({
                        IconButton(onClick = { query = "" }) {
                            LineIcon(Glyph.Close, description = stringResource(R.string.clear_search))
                        }
                    }) else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().testTag("collection_search"), shape = RoundedCornerShape(6.dp),
                )
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) {
                        val themeDescription = stringResource(R.string.choose_theme)
                        TextButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .semantics { contentDescription = themeDescription }) {
                            Text(selectedCategory?.category ?: stringResource(R.string.all_themes),
                                Modifier.weight(1f), textAlign = TextAlign.Start, color = QuietText,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            LineIcon(Glyph.Down, modifier = Modifier.size(18.dp), color = QuietText)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false },
                            modifier = Modifier.heightIn(max = 360.dp)) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.all_themes)) },
                                onClick = { categoryId = null; menuOpen = false })
                            categories.forEach { category ->
                                DropdownMenuItem(text = { Text(category.category) },
                                    onClick = { categoryId = category.categoryId; menuOpen = false })
                            }
                        }
                    }
                    val savedDescription = stringResource(R.string.saved_artworks)
                    FilterChip(selected = savedOnly, onClick = { savedOnly = !savedOnly },
                        label = { Text(stringResource(R.string.saved_only)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("collection_saved_filter")
                            .semantics { contentDescription = savedDescription },
                        leadingIcon = { LineIcon(Glyph.Bookmark, modifier = Modifier.size(16.dp), filled = savedOnly) })
                }
            }
        }
        if (filtered.isEmpty()) {
            item(key = "collection_empty", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.fillMaxWidth().heightIn(min = 240.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (savedOnly && query.isBlank() && selectedCategory == null) {
                        EmptyRoom(R.string.no_favorites_title, R.string.no_favorites_body)
                    } else EmptyRoom(R.string.no_matches_title, R.string.no_matches_body)
                    if (query.isNotBlank() || selectedCategory != null || savedOnly) {
                        TextButton(onClick = {
                            query = ""; categoryId = null; savedOnly = false; focusManager.clearFocus()
                        }, modifier = Modifier.heightIn(min = 48.dp).testTag("collection_reset")) {
                            Text(stringResource(R.string.reset_collection_filters))
                        }
                    }
                }
            }
        } else {
            items(filtered, key = { it.id }) { scene ->
                val previewLabel = stringResource(R.string.open_artwork, scene.title)
                Column {
                    Box {
                        ArtworkImage(scene, Modifier.fillMaxWidth().aspectRatio(9f / 20f).testTag("scene_${scene.id}")
                            .clip(RoundedCornerShape(3.dp))
                            .clickable(role = Role.Button, onClickLabel = previewLabel) { onPreview(scene.id) }, thumbnail = true)
                        Box(Modifier.align(Alignment.TopEnd).padding(3.dp)
                            .clip(RoundedCornerShape(24.dp)).background(Night.copy(alpha = .72f))) {
                            FavoriteButton(scene, scene.id in favorites, canFavorite, onClick = { onFavorite(scene.id) })
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(scene.title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button,
                            onClickLabel = previewLabel) { onPreview(scene.id) }.heightIn(min = 48.dp))
                }
            }
        }
    }
}

@Composable
private fun Settings(
    state: AppState, busy: Boolean, supportsLiveRotation: Boolean, scene: YoruScene?, repository: YoruRepository,
    onClockFailure: () -> Unit,
    onRotation: (Boolean) -> Unit, onTarget: (WallpaperTarget) -> Unit, onBrowseCollection: () -> Unit,
    onLivePicker: () -> Unit, onInformation: (Information) -> Unit, onPublisher: () -> Unit,
) {
    val saved by repository.clock.collectAsStateWithLifecycle()
    var clock by remember(saved) { mutableStateOf(saved) }
    val scope = rememberCoroutineScope()
    fun persist(next: ClockSettings) {
        clock = next
        scope.launch {
            if (!repository.setClock(next)) {
                clock = repository.clock.value
                onClockFailure()
            }
        }
    }
    val scroll = rememberScrollState()
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 12.dp)) {
            if (supportsLiveRotation) {
                ClockControls(clock = clock, enabled = !busy, changeClock = ::persist,
                    previewClock = { clock = it }, saveClock = { persist(clock) })
                Text(stringResource(R.string.clock_home_only), color = QuietText, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 8.dp))
                SettingsHeading(stringResource(R.string.live_wallpaper))
                SettingsRow(stringResource(R.string.open_wallpaper_picker), value = stringResource(R.string.live_wallpaper_body),
                    enabled = !busy, onClick = onLivePicker)
                Text(stringResource(R.string.system_picker_note), style = MaterialTheme.typography.bodySmall, color = QuietText)
            }
            SettingsHeading(stringResource(R.string.daily_section))
            SwitchRow(stringResource(R.string.daily_rotation), checked = state.autoRotation,
                enabled = !busy && !state.stateCorrupt, modifier = Modifier.testTag("rotation_switch"), onChange = onRotation)
            Text(stringResource(R.string.daily_rotation_body), color = QuietText, style = MaterialTheme.typography.bodyMedium)
            if (!supportsLiveRotation && !state.stateCorrupt) {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.legacy_rotation_setup), color = QuietText,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("legacy_rotation_guidance"))
                Spacer(Modifier.height(10.dp))
                PaperAction(onClick = onBrowseCollection, enabled = !busy, style = PaperActionStyle.LEAF,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("legacy_static_setup")) {
                    Text(stringResource(R.string.choose_static_wallpaper))
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.daily_target), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(10.dp))
            TargetChoices(state.target, enabled = !busy && !state.stateCorrupt, onSelect = onTarget)
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.daily_timing), color = QuietText, style = MaterialTheme.typography.bodySmall)
            if (!supportsLiveRotation) {
                SettingsHeading(stringResource(R.string.live_wallpaper))
                Text(stringResource(R.string.live_requires_android14), style = MaterialTheme.typography.bodyMedium,
                    color = QuietText, modifier = Modifier.testTag("live_requires_android14"))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.live_legacy_hold), style = MaterialTheme.typography.bodySmall, color = QuietText)
            }
            SettingsHeading(stringResource(R.string.about_section))
            listOf(
                Information.About to R.string.about_title,
                Information.Privacy to R.string.privacy_title,
                Information.Licenses to R.string.licenses_title,
                Information.Support to R.string.support_title,
            ).forEach { (page, title) -> SettingsRow(stringResource(title), onClick = { onInformation(page) }) }
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), color = QuietText,
                style = MaterialTheme.typography.bodySmall)
            val publisherDescription = stringResource(R.string.publisher_link_description)
            PaperAction(onClick = onPublisher, style = PaperActionStyle.LINK,
                modifier = Modifier.semantics { contentDescription = publisherDescription }) {
                Text(stringResource(R.string.publisher_credit), style = MaterialTheme.typography.bodySmall, color = Mist)
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        if (supportsLiveRotation && maxWidth >= 600.dp && maxWidth > maxHeight) {
            Row(Modifier.widthIn(max = 900.dp).fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(.48f).fillMaxHeight().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    SettingsTitle(showClock = true)
                    ClockPreview(scene, clock, Modifier.weight(1f).fillMaxWidth())
                }
                controls(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            val previewHeight = (maxHeight * .28f).coerceIn(86.dp, 172.dp)
            Column(Modifier.widthIn(max = 600.dp).fillMaxSize()) {
                Row(Modifier.fillMaxWidth().paper(PaperLeaf, PaperLevel.STOCK).crease()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1.4f)) { SettingsTitle(showClock = supportsLiveRotation) }
                    if (supportsLiveRotation) ClockPreview(scene, clock, Modifier.weight(1f).height(previewHeight))
                }
                controls(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SettingsTitle(showClock: Boolean) {
    Text(stringResource(R.string.settings_heading), Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineLarge)
    if (showClock) {
        Text(stringResource(R.string.wallpaper_clock), style = MaterialTheme.typography.bodyMedium, color = QuietText)
    }
}

@Composable
private fun BottomTabs(selected: Destination, onSelect: (Destination) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup()) {
        Destination.entries.forEach { item ->
            val active = selected == item
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight().heightIn(min = 58.dp)
                    .testTag("nav_${item.name.lowercase()}")
                    .selectable(selected = active, role = Role.Tab, onClick = { onSelect(item) })
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.Top),
            ) {
                Box(Modifier.size(44.dp, 28.dp).paper(if (active) PaperInk else PaperStock, PaperLevel.STOCK, grain = false),
                    contentAlignment = Alignment.Center) {
                    PaperIcon(item.icon, tint = if (active) PaperStock else PaperInk)
                }
                Text(stringResource(item.label), Modifier.fillMaxWidth(),
                    color = if (active) PaperInk else PaperMuted, style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun SceneDetail(
    scene: YoruScene, favorite: Boolean, canFavorite: Boolean, canApply: Boolean,
    onClose: () -> Unit, onFavorite: () -> Unit, onApply: () -> Unit,
) {
    var fullScreen by rememberSaveable(scene.id) { mutableStateOf(false) }
    val detailScroll = rememberScrollState()
    val dismiss = { if (fullScreen) fullScreen = false else onClose() }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(onBack = dismiss)
        if (fullScreen) {
            FullScreenArtwork(scene, onClose = { fullScreen = false })
        } else {
            Surface(Modifier.fillMaxSize().testTag("scene_detail"), color = Night) {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onClose) { LineIcon(Glyph.Back, description = stringResource(R.string.back)) }
                        Text(stringResource(R.string.scene_number, scene.id), modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.labelSmall, color = QuietText, textAlign = TextAlign.Center)
                        IconButton(onClick = { fullScreen = true }, modifier = Modifier.testTag("detail_fullscreen")) {
                            PaperIcon(R.drawable.paper_expand, description = stringResource(R.string.open_full_preview))
                        }
                        FavoriteButton(scene, favorite, canFavorite, onFavorite)
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp)) {
                        // The complete composition is visible first; its caption and
                        // provenance follow below in the same scrollable reading area.
                        val portraitHeight = minOf(maxHeight, minOf(maxWidth, 540.dp) * 20f / 9f)
                        Column(Modifier.fillMaxSize().verticalScroll(detailScroll),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            ArtworkImage(scene, Modifier.height(portraitHeight).aspectRatio(9f / 20f).testTag("scene_detail_artwork"))
                            Spacer(Modifier.height(24.dp))
                            Text(scene.title, style = MaterialTheme.typography.headlineLarge,
                                modifier = Modifier.fillMaxWidth().semantics { heading() })
                            Spacer(Modifier.height(8.dp))
                            Text(scene.category, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = Mist)
                            Spacer(Modifier.height(20.dp))
                            Text(scene.subject, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.height(12.dp))
                            Text(scene.setting, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium, color = QuietText)
                            Spacer(Modifier.height(28.dp))
                        }
                    }
                    PaperAction(onClick = onApply, enabled = canApply,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).heightIn(min = 50.dp).testTag("detail_apply")) {
                        PaperIcon(R.drawable.paper_apply)
                        Text(stringResource(R.string.set_wallpaper))
                    }
                }
            }
        }
    }
}

@Composable
private fun ApplyDialog(
    daily: Boolean, initialTarget: WallpaperTarget, busy: Boolean, failed: Boolean,
    failureMessage: String?,
    onDismiss: () -> Unit, onApply: (WallpaperTarget) -> Unit,
) {
    var target by rememberSaveable { mutableStateOf(initialTarget) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.apply_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            // The dialog constrains this body; destinations and errors must remain reachable.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Keep the selected destination visible before explanatory copy,
                // including when large type leaves a short scroll viewport.
                TargetChoices(target, !busy) { target = it }
                Spacer(Modifier.height(20.dp))
                Text(stringResource(if (daily) R.string.apply_daily_body else R.string.apply_manual_body))
                if (failed) {
                    Spacer(Modifier.height(16.dp))
                    Text(failureMessage ?: stringResource(R.string.apply_failed), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onApply(target) }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("apply_confirm")) {
                Text(stringResource(if (busy) R.string.setting_wallpaper else R.string.set_wallpaper))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
        },
        containerColor = PaperShadow,
    )
}

@Composable
private fun TargetChoices(target: WallpaperTarget, enabled: Boolean, onSelect: (WallpaperTarget) -> Unit) {
    Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WallpaperTarget.entries.forEach { choice ->
            val selected = choice == target
            val label = when (choice) {
                WallpaperTarget.HOME -> R.string.target_home
                WallpaperTarget.LOCK -> R.string.target_lock
                WallpaperTarget.BOTH -> R.string.target_both
            }
            val description = stringResource(when (choice) {
                WallpaperTarget.HOME -> R.string.target_home_description
                WallpaperTarget.LOCK -> R.string.target_lock_description
                WallpaperTarget.BOTH -> R.string.target_both_description
            })
            Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(6.dp))
                .background(if (selected) Color(0xFF30291F) else PaperShadow)
                .border(1.dp, if (selected) Lamplight else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(6.dp))
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = { onSelect(choice) })
                .semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
                Text(stringResource(label), modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (!enabled) QuietText else if (selected) Lamplight else PaperEdge)
            }
        }
    }
}

@Composable
private fun InformationDialog(
    page: Information, onClose: () -> Unit, onInformation: (Information) -> Unit, onOpenLink: (Int) -> Unit,
) {
    val title = when (page) {
        Information.About -> R.string.about_title
        Information.Privacy -> R.string.privacy_title
        Information.Licenses -> R.string.licenses_title
        Information.Support -> R.string.support_title
        Information.Fraunces -> R.string.fraunces_license
        Information.Instrument -> R.string.instrument_license
        Information.SoftwareNotices -> R.string.software_notices
        Information.PrivacyPolicy -> R.string.privacy_policy_title
        Information.Doto -> R.string.doto_license
        Information.IbmPlexMono -> R.string.ibm_plex_license
        Information.BarlowCondensed -> R.string.barlow_license
    }
    val resources = LocalResources.current
    val noticeResource = when (page) {
        Information.Fraunces -> R.raw.fraunces_ofl
        Information.Instrument -> R.raw.instrument_sans_ofl
        Information.SoftwareNotices -> R.raw.third_party_notices
        Information.Doto -> R.raw.doto_ofl
        Information.IbmPlexMono -> R.raw.ibm_plex_mono_ofl
        Information.BarlowCondensed -> R.raw.barlow_condensed_ofl
        else -> null
    }
    val license by produceState<String?>(null, page, resources) {
        value = if (noticeResource != null) {
            withContext(Dispatchers.IO) {
                runCatching {
                    resources.openRawResource(noticeResource)
                        .bufferedReader().use { it.readText() }
                }.getOrElse { resources.getString(R.string.license_load_error) }
            }
        } else null
    }
    val scrollState = key(page) { rememberScrollState() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(scrollState)) {
                when (page) {
                    Information.About -> {
                        Text(stringResource(R.string.about_body))
                        Spacer(Modifier.height(18.dp))
                        Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall)
                    }
                    Information.Privacy -> {
                        Text(stringResource(R.string.privacy_body))
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { onInformation(Information.PrivacyPolicy) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("privacy_policy_open")) {
                            Text(stringResource(R.string.privacy_policy_open))
                        }
                    }
                    Information.PrivacyPolicy -> PrivacyPolicyContent(
                        onSupport = { onOpenLink(R.string.support_url) },
                    )
                    Information.Licenses -> {
                        Text(stringResource(R.string.licenses_body))
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { onInformation(Information.Fraunces) }) { Text(stringResource(R.string.fraunces_license)) }
                        TextButton(onClick = { onInformation(Information.Instrument) }) { Text(stringResource(R.string.instrument_license)) }
                        TextButton(onClick = { onInformation(Information.Doto) }) { Text(stringResource(R.string.doto_license)) }
                        TextButton(onClick = { onInformation(Information.IbmPlexMono) }) { Text(stringResource(R.string.ibm_plex_license)) }
                        TextButton(onClick = { onInformation(Information.BarlowCondensed) }) { Text(stringResource(R.string.barlow_license)) }
                        TextButton(onClick = { onInformation(Information.SoftwareNotices) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("software_notices_open")) {
                            Text(stringResource(R.string.software_notices))
                        }
                        TextButton(onClick = { onOpenLink(R.string.source_url) }) { Text(stringResource(R.string.source_code)) }
                    }
                    Information.Support -> {
                        Text(stringResource(R.string.support_body))
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = { onOpenLink(R.string.support_url) }) { Text(stringResource(R.string.open_support)) }
                    }
                    else -> SelectionContainer { Text(license ?: stringResource(R.string.artwork_loading), style = MaterialTheme.typography.bodySmall) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.close)) } },
        containerColor = PaperShadow,
    )
}

@Composable
private fun FavoriteButton(scene: YoruScene, favorite: Boolean, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        LineIcon(Glyph.Bookmark, filled = favorite,
            color = if (!enabled) QuietText.copy(alpha = .55f) else if (favorite) Lamplight else PaperEdge,
            description = stringResource(if (favorite) R.string.unsave_artwork else R.string.save_artwork, scene.title))
    }
}

@Composable
private fun RecoveryNotice(onSupport: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(PaperShadow).padding(horizontal = 24.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.state_recovery_title), style = MaterialTheme.typography.titleSmall, color = Lamplight)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.state_recovery_body), style = MaterialTheme.typography.bodySmall, color = QuietText)
        TextButton(onClick = onSupport, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.support_title)) }
    }
}

@Composable
private fun EmptyRoom(@StringRes title: Int, @StringRes body: Int) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        LineIcon(Glyph.Fold, modifier = Modifier.size(34.dp), color = Mist)
        Spacer(Modifier.height(20.dp))
        Text(stringResource(title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = QuietText, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SectionLabel(@StringRes title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.labelSmall, color = Mist,
        modifier = Modifier.semantics { heading() })
}

@Composable
private fun LineIcon(
    glyph: Glyph, modifier: Modifier = Modifier, color: Color = LocalContentColor.current,
    description: String? = null, filled: Boolean = false,
) {
    Canvas(modifier.size(22.dp).then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier)) {
        val scale = size.minDimension / 24f
        fun point(x: Float, y: Float) = Offset(x * scale, y * scale)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) = drawLine(color, point(x1, y1), point(x2, y2), 1.6f * scale, StrokeCap.Round)
        fun outline(path: Path) = drawPath(path, color, style = Stroke(1.6f * scale, cap = StrokeCap.Round))
        when (glyph) {
            Glyph.Fold -> {
                val p = Path().apply { moveTo(3*scale,5*scale); lineTo(10*scale,8*scale); lineTo(17*scale,5*scale); lineTo(21*scale,7*scale); lineTo(21*scale,20*scale); lineTo(17*scale,18*scale); lineTo(10*scale,21*scale); lineTo(3*scale,18*scale); close() }
                outline(p); line(10f,8f,10f,21f); line(17f,5f,17f,18f)
            }
            Glyph.Bookmark -> {
                val p = Path().apply { moveTo(6*scale,3*scale); lineTo(18*scale,3*scale); lineTo(18*scale,21*scale); lineTo(12*scale,17*scale); lineTo(6*scale,21*scale); close() }
                if (filled) drawPath(p,color) else outline(p)
            }
            Glyph.Back -> { line(16f,4f,8f,12f); line(8f,12f,16f,20f) }
            Glyph.Close -> { line(6f,6f,18f,18f); line(6f,18f,18f,6f) }
            Glyph.Arrow -> { line(5f,12f,19f,12f); line(14f,7f,19f,12f); line(14f,17f,19f,12f) }
            Glyph.Search -> { drawCircle(color,6.2f*scale,point(10f,10f),style=Stroke(1.6f*scale)); line(15f,15f,21f,21f) }
            Glyph.Down -> { line(5f,9f,12f,16f); line(12f,16f,19f,9f) }
        }
    }
}
