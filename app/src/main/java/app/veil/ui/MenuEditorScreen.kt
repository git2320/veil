package app.veil.ui

import app.veil.R
import app.veil.core.tr
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import app.veil.ui.theme.VeilTextButton as TextButton
import app.veil.ui.theme.VeilButton as Button
import app.veil.ui.theme.VeilProgress as CircularProgressIndicator
import app.veil.ui.theme.VeilLinearProgress as LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import app.veil.AppState
import app.veil.core.*
import app.veil.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class MenuSelection(val id: String?, val slot: MenuSlot?)
private data class MenuNotice(val text: String, val serial: Int, val addPage: Boolean = false)
private data class MenuDrag(val source: MenuSelection, val point: Offset, val home: Rect,
    val target: MenuSlot? = null, val pool: Boolean = false, val returning: Boolean = false)

@Composable
fun MenuEditorScreen(app: AppState) {
    val original = LocalViewConfiguration.current
    val config = remember(original) { object : ViewConfiguration by original { override val longPressTimeoutMillis = 300L } }
    CompositionLocalProvider(LocalViewConfiguration provides config) { MenuEditorContent(app) }
}

@Composable
private fun MenuEditorContent(app: AppState) {
    val c = C.c; val store = app.menu; val layout = store.layout; val labels = app.prefs.menuLabels
    val ink = S.current.eink
    val actions = menuActions(app); val seenAtEntry = remember { app.prefs.menuSeenVersion }
    val density = LocalDensity.current; val haptics = LocalHapticFeedback.current
    val scroll = rememberScrollState(); val snackbar = remember { SnackbarHostState() }
    val slotBounds = remember { mutableMapOf<MenuSlot,Rect>() }
    val poolBounds = remember { mutableMapOf<String,Rect>() }
    var viewport by remember { mutableStateOf(Rect.Zero) }
    var poolArea by remember { mutableStateOf(Rect.Zero) }
    var editorOrigin by remember { mutableStateOf(Offset.Zero) }
    var selected by remember { mutableStateOf<MenuSelection?>(null) }
    var drag by remember { mutableStateOf<MenuDrag?>(null) }
    var flash by remember { mutableStateOf<MenuSlot?>(null) }
    var notice by remember { mutableStateOf<MenuNotice?>(null) }
    var serial by remember { mutableIntStateOf(0) }
    fun notify(text: String, addPage: Boolean = false) { notice = MenuNotice(text,++serial,addPage) }
    fun change(value: MenuLayout?) { store.change(value) }
    fun add(id: String, page: Int? = null) {
        val slot = store.layout.firstEmpty(page)
        if (slot == null) { notify(tr(R.string.ui_menu_is_full),store.layout.pages.size < 3); return }
        change(store.layout.place(id,slot))
    }
    fun remove(slot: MenuSlot) {
        if (store.layout[slot] == "settings") notify(tr(R.string.ui_settings_must_stay_in_the_menu))
        else change(store.layout.remove(slot))
    }
    fun target(point: Offset) {
        val d = drag ?: return
        if (d.returning) return
        val hovered = if (viewport.contains(point)) store.layout.slots.firstOrNull { slotBounds[it]?.contains(point) == true } else null
        val inPool = viewport.contains(point) && poolArea.contains(point)
        if (hovered != d.target || inPool != d.pool) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        drag = d.copy(point = point,target = hovered,pool = inPool)
    }
    fun drop(cancel: Boolean = false) {
        val d = drag ?: return
        val source = d.source; val id = source.id ?: return
        if (!cancel && d.target != null) {
            val next = if (source.slot != null) store.layout.swap(source.slot,d.target) else store.layout.place(id,d.target)
            if (next != null && store.change(next)) { drag = null; return }
            if (source.slot == null && store.layout[d.target] == "settings") notify(tr(R.string.ui_settings_must_stay_in_the_menu))
        } else if (!cancel && d.pool && source.slot != null) {
            if (id == "settings") notify(tr(R.string.ui_settings_must_stay_in_the_menu))
            else { remove(source.slot); drag = null; return }
        }
        val home = source.slot?.let { slotBounds[it] } ?: poolBounds[id] ?: d.home
        drag = d.copy(home = home,returning = true)
    }
    LaunchedEffect(Unit) { store.seen() }
    LaunchedEffect(app.shield) { if (app.shield) { drag = null; selected = null } }
    LaunchedEffect(notice?.serial) {
        val n = notice ?: return@LaunchedEffect
        val action = if (n.addPage) tr(R.string.ui_add_page) else null
        if (snackbar.showSnackbar(n.text,actionLabel = action,duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) {
            if (n.addPage) change(store.layout.addPage())
        }
    }
    LaunchedEffect(drag?.returning) { if (drag?.returning == true) { delay(200); drag = null } }
    LaunchedEffect(drag != null) {
        var last = withFrameNanos { it }
        while (drag != null) {
            val now = withFrameNanos { it }; val dt = ((now - last) / 1_000_000_000f).coerceAtMost(0.05f); last = now
            val d = drag ?: break
            if (d.returning || viewport.height <= 0) continue
            val edge = with(density) { 64.dp.toPx() }; val max = with(density) { 900.dp.toPx() }
            val speed = when {
                d.point.y < viewport.top + edge -> -((viewport.top + edge - d.point.y) / edge).coerceIn(0f,1f) * max
                d.point.y > viewport.bottom - edge -> ((d.point.y - viewport.bottom + edge) / edge).coerceIn(0f,1f) * max
                else -> 0f
            }
            if (speed != 0f) { scroll.scrollBy(speed * dt); target(d.point) }
        }
    }
    LaunchedEffect(app.menuEditorFocus) {
        val focus = app.menuEditorFocus ?: return@LaunchedEffect
        withFrameNanos { }
        val bounds = slotBounds[focus]
        if (bounds != null) {
            val delta = when { bounds.top < viewport.top -> bounds.top - viewport.top; bounds.bottom > viewport.bottom -> bounds.bottom - viewport.bottom; else -> 0f }
            if (delta != 0f) scroll.animateScrollTo((scroll.value + delta).roundToInt().coerceAtLeast(0))
        }
        repeat(5) { flash = focus; delay(100); flash = null; delay(100) }
    }

    fun Modifier.dragItem(source: MenuSelection): Modifier = pointerInput(source) {
        detectDragGesturesAfterLongPress(
            onDragStart = { at ->
                val bounds = source.slot?.let { slotBounds[it] } ?: source.id?.let { poolBounds[it] }
                if (bounds != null && source.id != null) {
                    drag = MenuDrag(source,bounds.topLeft + at,bounds)
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            },
            onDrag = { change, amount -> change.consume(); drag?.let { target(it.point + amount) } },
            onDragEnd = { drop() },onDragCancel = { drop(true) },
        )
    }

    @Composable fun cell(slot: MenuSlot, id: String?) {
        val item = id?.let { actions[it] }
        val source = MenuSelection(id,slot)
        val d = drag
        val hovered = d?.target == slot
        val valid = d?.let { moving -> moving.source.slot?.let { store.layout.swap(it,slot) } ?: moving.source.id?.let { store.layout.place(it,slot) } } != null
        val highlight = drag == null && flash == slot
        val origin = d?.source?.slot
        val destination = d?.target
        val shift = if (d != null && !d.returning && slot == destination && valid && origin != null) {
            val from = slotBounds[origin]; val to = slotBounds[slot]
            if (from != null && to != null) from.topLeft-to.topLeft else Offset.Zero
        } else Offset.Zero
        val animatedShift by animateOffsetAsState(shift,tween(180))
        val picked = d?.source == source
        val shrink by animateFloatAsState(if (picked) 0.85f else 1f,tween(140))
        Box(Modifier.fillMaxSize().onGloballyPositioned { coords -> slotBounds[slot] = Rect(coords.positionInWindow(),coords.size.toSize()) }
            .then(if (id != null) Modifier.dragItem(source) else Modifier)
            .clickable(interactionSource = remember { MutableInteractionSource() },indication = null) { selected = source }
            .then(if (highlight) Modifier.border(2.dp,if (hovered && !valid) c.danger else c.accent,RoundedCornerShape(S.card)) else Modifier)
            .semantics { contentDescription = "${slot.label}：${item?.label ?: tr(R.string.ui_empty_slot)}" }) {
            MenuTile(item,labels,edit = true,modifier = Modifier.graphicsLayer {
                translationX = animatedShift.x; translationY = animatedShift.y; scaleX = shrink; scaleY = shrink
                alpha = if (picked && (ink || d?.target?.let { store.layout[it] != null && store.layout.swap(slot,it) != null } == true)) 0f else if (picked) 0.2f else 1f
            })
            if (id != null) {
                if (id == "settings") Box(Modifier.align(Alignment.TopEnd).size(D.touch),contentAlignment = Alignment.TopEnd) {
                    Icon(Icons.Rounded.Lock,tr(R.string.ui_settings_must_stay_in_the_menu),tint = c.textDim,modifier = Modifier.padding(D.s1).size(D.s4))
                }
            }
        }
    }
    @Composable fun sectionTitle(title: String) {
        Text(title,style = T.caption,color = c.textDim,modifier = Modifier.padding(start = D.s4 * 2,end = D.s4,top = D.s6,bottom = D.s2))
    }
    @Composable fun card(page: Int, content: @Composable () -> Unit) {
        Box(Modifier.zIndex(if (drag?.target?.page == page) 1f else 0f).padding(horizontal = D.s4).fillMaxWidth().styleSurface(c.surface,elevation = 2.dp)) { content() }
    }

    NativeStylePage { Box(Modifier.fillMaxSize().background(if (S.current.material.glass) Color.Transparent else c.bg).statusBarsPadding().navigationBarsPadding().onGloballyPositioned { editorOrigin = it.positionInWindow() }) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(D.bar).padding(horizontal = D.s1),verticalAlignment = Alignment.CenterVertically) {
                IconBtn(Icons.AutoMirrored.Rounded.ArrowBack,tr(R.string.ui_back),onClick = { app.closeMenuEditor() })
                Text(tr(R.string.ui_customize_menu),style = T.title,color = c.text,maxLines = 1,overflow = TextOverflow.Ellipsis,modifier = Modifier.weight(1f).padding(start = D.s1))
                IconBtn(Icons.AutoMirrored.Rounded.Undo,tr(R.string.ui_undo),onClick = { store.undo() },enabled = store.undoCount > 0)
                TextButton(onClick = { change(MenuLayout.defaults()) }) { Text(tr(R.string.ui_restore_defaults),style = T.caption,color = c.accent) }
            }
            Column(Modifier.weight(1f).widthIn(max = MenuMetrics.maxWidth).fillMaxWidth().align(Alignment.CenterHorizontally)
                .onGloballyPositioned { viewport = Rect(it.positionInWindow(),it.size.toSize()) }.verticalScroll(scroll)) {
                layout.pages.forEachIndexed { p,row ->
                    sectionTitle(tr(R.string.ui_page ,(p + 1).toString()))
                    card(p) { MenuSlotGrid(row,labels) { i,id -> cell(MenuSlot(p,i),id) } }
                }
                if (layout.pages.size < 3) TextButton(onClick = { change(store.layout.addPage()) },modifier = Modifier.fillMaxWidth().heightIn(min = D.touch)) {
                    Icon(Icons.Rounded.Add,null,modifier = Modifier.size(D.icon)); Spacer(Modifier.width(D.s1)); Text(tr(R.string.ui_add_page),style = T.bodyStrong)
                }
                sectionTitle(tr(R.string.ui_fixed_row))
                card(-1) { MenuSlotGrid(layout.fixed,labels) { i,id -> cell(MenuSlot(-1,i),id) } }
                Column(Modifier.fillMaxWidth().onGloballyPositioned { poolArea = Rect(it.positionInWindow(),it.size.toSize()) }) {
                    sectionTitle(tr(R.string.ui_available))
                    Box(Modifier.padding(horizontal = D.s4).fillMaxWidth().styleSurface(c.surface,elevation = 2.dp).heightIn(min = D.touch)) {
                        MenuSlotGrid(layout.available.map { it.id },labels) { _,id ->
                            if (id != null) {
                                val item = actions[id]; val source = MenuSelection(id,null)
                                Box(Modifier.fillMaxSize().onGloballyPositioned { poolBounds[id] = Rect(it.positionInWindow(),it.size.toSize()) }.dragItem(source)
                                    .clickable(interactionSource = remember { MutableInteractionSource() },indication = null) { selected = source }
                                    .semantics { contentDescription = tr(R.string.ui_available_da1b4 ,(item?.label).toString()) }) {
                                    MenuTile(item,labels,edit = true,modifier = Modifier.alpha(if (drag?.source == source) if (ink) 0f else 0.3f else 1f))
                                    if (MenuCatalog.features.first { it.id == id }.introduced > seenAtEntry) Text(tr(R.string.ui_new),style = T.caption,color = c.onAccent,
                                        modifier = Modifier.align(Alignment.TopStart).padding(start = D.s1,top = D.s1).heightIn(min = D.s4).background(c.accent,RoundedCornerShape(D.s1)).padding(horizontal = D.s1))
                                }
                            }
                        }
                    }
                }
                Text(tr(R.string.ui_drag_to_move_drag_below_to_remove_tap_to_add),style = T.caption,color = c.textDim,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = D.s6,vertical = D.s4))
                Spacer(Modifier.height(96.dp))
            }
        }
        drag?.let { d ->
            val size = with(density) { D.touch.toPx() }
            val at = if (d.returning) d.home.topLeft + Offset(0f,with(density) { D.s1.toPx() }) else d.point - Offset(d.home.width/2,size/2)
            val offset by animateOffsetAsState(at - editorOrigin,animationSpec = if (d.returning) tween(180) else snap())
            val scale by animateFloatAsState(if (d.returning) 1f else 1.05f,tween(120))
            val item = actions[d.source.id]
            Column(Modifier.offset { IntOffset(offset.x.roundToInt(),offset.y.roundToInt()) }.width(with(density) { d.home.width.toDp() })
                .graphicsLayer { scaleX = scale; scaleY = scale }.clearAndSetSemantics { },horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(D.touch).graphicsLayer { shadowElevation = if (ink) 0f else 8.dp.toPx(); shape = CircleShape; clip = false }
                    .styleSurface(c.pill,CircleShape,outline = false),contentAlignment = Alignment.Center) {
                    item?.let { Icon(it.icon,null,tint = when { it.danger -> c.danger; it.active -> c.accent; else -> c.text },modifier = Modifier.size(D.icon)) }
                }
                if (labels) Text(item?.label.orEmpty(),style = T.caption,color = c.text,maxLines = 1,overflow = TextOverflow.Ellipsis)
                if (d.pool) Text(if (d.source.id == "settings") tr(R.string.ui_settings_stay_in_the_bottom_row) else tr(R.string.ui_release_to_remove),style = T.caption,color = c.text)
            }
        }
        SnackbarHost(snackbar,Modifier.align(Alignment.BottomCenter).padding(D.s4))
    } }

    selected?.let { choice ->
        val id = choice.id; val slot = choice.slot
        val item = id?.let { actions[it] }
        VeilSheet({ selected = null }) {
            Text(item?.label ?: tr(R.string.ui_add_feature),style = T.title,color = c.text,modifier = Modifier.padding(D.s4))
            Column(Modifier.fillMaxWidth().weight(1f,fill = false).verticalScroll(rememberScrollState())) {
                @Composable fun option(label: String, enabled: Boolean = true, danger: Boolean = false, run: () -> Unit) {
                    ListRow(label,modifier = Modifier.alpha(if (enabled) 1f else 0.35f),titleColor = if (danger) c.danger else c.text,
                        onClick = if (enabled) ({ selected = null; run() }) else null)
                }
                if (id == null && slot != null) {
                    MenuCatalog.features.filter { it.id !in store.layout.used }.groupBy { it.group }.forEach { (group,features) ->
                        Text(group,style = T.caption,color = c.textDim,modifier = Modifier.padding(horizontal = D.s4,vertical = D.s2))
                        features.forEach { feature -> option(actions[feature.id]?.label ?: feature.id) { change(store.layout.place(feature.id,slot)) } }
                    }
                } else if (id != null) {
                    if (slot != null) {
                        option(tr(R.string.ui_move_left),store.layout.adjacent(slot,-1) != null) { change(store.layout.adjacent(slot,-1)) }
                        option(tr(R.string.ui_move_right),store.layout.adjacent(slot,1) != null) { change(store.layout.adjacent(slot,1)) }
                    }
                    for (page in store.layout.pages.indices.toList() + -1) {
                        if (id == "settings") continue
                        val empty = store.layout.firstEmpty(page)
                        val destination = if (page == -1) tr(if (slot == null) R.string.ui_add_to_fixed_row else R.string.ui_move_to_fixed_row)
                            else tr(if (slot == null) R.string.ui_add_to_page else R.string.ui_move_to_page,page+1)
                        option(destination + if (empty == null) tr(R.string.ui_full) else "",empty != null) {
                            if (empty != null) {
                                if (slot == null) add(id,page) else change(store.layout.swap(slot,empty))
                            }
                        }
                    }
                    if (slot != null) option(tr(R.string.ui_remove),id != "settings",danger = true) { remove(slot) }
                }
            }
        }
    }
}

