package app.Nana.ui.screens

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.Nana.R
import app.Nana.auth.AuthState
import app.Nana.profile.AvatarChoice
import app.Nana.profile.Avatars
import app.Nana.profile.CropMath
import app.Nana.profile.ProfilePhotos
import app.Nana.profile.ProfileUi
import app.Nana.ui.components.CenteredTopBar
import app.Nana.ui.components.PillButton
import app.Nana.ui.theme.LocalPalette
import app.Nana.ui.theme.Nana
import app.Nana.ui.theme.themedBackground
import coil.compose.AsyncImage
import coil.request.ImageRequest

class ProfileActions(
    val onBack: () -> Unit = {},
    val onName: (String) -> Unit = {},
    /** Commits the picker's choice (null = remove → monogram for guests, Google photo for accounts). */
    val onSaveAvatar: (AvatarChoice?) -> Unit = {},
    val onChoosePhoto: () -> Unit = {},
    val onCropSave: (RectF) -> Unit = {},
    val onCropCancel: () -> Unit = {},
    /** The picker was cancelled after a new photo was cropped: delete that unsaved file. */
    val onDiscardPhoto: (String) -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onSwitchAccount: () -> Unit = {},
    val onListening: () -> Unit = {},
)

/** The profile picture: a supplied avatar, the private photo, the Google photo, or the monogram. Always a circle. */
@Composable
fun ProfileAvatar(name: String, choice: AvatarChoice, size: Dp, modifier: Modifier = Modifier, googlePhoto: String? = null) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }
    Box(modifier.size(size).clip(CircleShape).background(Nana.Raised2), contentAlignment = Alignment.Center) {
        when (choice) {
            is AvatarChoice.Preset -> Avatars.find(choice.id)?.let { a ->
                // Pixel art: nearest-neighbour when enlarged keeps the pixels crisp; smooth filtering when reduced.
                Image(ImageBitmap.imageResource(a.drawable), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                    filterQuality = if (px >= 384) FilterQuality.None else FilterQuality.Low)
            } ?: Monogram(name, size)
            is AvatarChoice.Photo -> {
                val file = remember(choice.file) { ProfilePhotos.file(ctx, choice.file) }
                var failed by remember(choice.file) { mutableStateOf(false) }
                if (failed) Monogram(name, size)
                else AsyncImage(remember(choice.file, px) { ImageRequest.Builder(ctx).data(file).size(px).build() }, null, Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop, onError = { failed = true })
            }
            AvatarChoice.Google -> {
                var failed by remember(googlePhoto) { mutableStateOf(googlePhoto == null) }
                if (failed) Monogram(name, size)
                else AsyncImage(remember(googlePhoto, px) { ImageRequest.Builder(ctx).data(googlePhoto).size(px).build() }, null, Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop, onError = { failed = true })
            }
            AvatarChoice.None -> Monogram(name, size)
        }
    }
}

@Composable
private fun Monogram(name: String, size: Dp) {
    val initial = name.trim().firstOrNull()?.uppercase()
    if (initial != null) Text(initial, style = if (size >= 72.dp) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleMedium, color = Nana.Text)
    else Icon(Icons.Rounded.Person, null, tint = Nana.Text, modifier = Modifier.size(size * 0.5f))
}

/** Home and Settings: the 44 dp picture in a 48 dp target that opens Profile. */
@Composable
fun ProfileAvatarButton(profile: ProfileUi, onClick: () -> Unit) {
    val label = stringResource(R.string.cd_profile)
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        ProfileAvatar(profile.name, profile.shown, 44.dp, googlePhoto = profile.googlePhoto)
    }
}

@Composable
fun ProfileScreen(
    ui: ProfileUi, cropSource: Bitmap?, pendingPhoto: String?, actions: ProfileActions, contentPadding: PaddingValues,
    modifier: Modifier = Modifier, initialPickerOpen: Boolean = false, initialSelection: AvatarChoice? = null,
) {
    var picker by rememberSaveable { mutableStateOf(initialPickerOpen) }
    Box(modifier.fillMaxSize().themedBackground()) {
        ProfileBody(ui, actions, contentPadding) { picker = true }
        if (picker) AvatarPicker(ui, pendingPhoto, initialSelection ?: pendingPhoto?.let { AvatarChoice.Photo(it) } ?: ui.shown, actions,
            onDone = { picker = false })
        if (cropSource != null) PhotoCropper(cropSource, actions.onCropSave, actions.onCropCancel)
    }
}

@Composable
private fun ProfileBody(ui: ProfileUi, a: ProfileActions, padding: PaddingValues, openPicker: () -> Unit) {
    var name by remember(ui.scope, ui.name) { mutableStateOf(ui.name) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 24.dp)) {
        item { CenteredTopBar(stringResource(R.string.profile_title), Modifier.statusBarsPadding(), onBack = a.onBack) }
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val pictureLabel = stringResource(R.string.cd_profile_picture, ui.name)
                Box(Modifier.clip(CircleShape).clickable(onClickLabel = stringResource(R.string.profile_change_picture), onClick = openPicker).semantics { contentDescription = pictureLabel }) {
                    ProfileAvatar(ui.name, ui.shown, 96.dp, googlePhoto = ui.googlePhoto)
                }
                Spacer(Modifier.height(14.dp))
                PillButton(stringResource(R.string.profile_change_picture), openPicker, primary = false)
                Spacer(Modifier.height(20.dp))
                val label = stringResource(R.string.profile_name)
                Text(label, style = MaterialTheme.typography.labelMedium, color = Nana.Muted, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                BasicTextField(
                    value = name, onValueChange = { name = it.take(40); a.onName(name) }, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Nana.Text, textDirection = TextDirection.Content), cursorBrush = SolidColor(Nana.Accent),
                    modifier = Modifier.fillMaxWidth().background(Nana.Raised2, RoundedCornerShape(12.dp)).padding(14.dp).semantics { contentDescription = label },
                    decorationBox = { inner -> if (name.isEmpty()) Text(stringResource(R.string.profile_name_hint), color = Nana.Muted); inner() },
                )
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.profile_private_note), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, modifier = Modifier.fillMaxWidth())
            }
        }
        item { SettingsGroup(null) { NavRow(androidx.compose.material.icons.Icons.Rounded.DonutLarge, stringResource(R.string.la_title), stringResource(R.string.la_profile_body), a.onListening) } }
        item { SettingsGroup(stringResource(R.string.profile_account)) { AccountSection(ui, a) } }
    }
}

@Composable
private fun AccountSection(ui: ProfileUi, a: ProfileActions) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        when (val s = ui.auth) {
            is AuthState.SignedIn -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProfileAvatar(s.name ?: ui.name, if (s.photoUrl != null) AvatarChoice.Google else AvatarChoice.None, 40.dp, googlePhoto = s.photoUrl)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name ?: stringResource(R.string.profile_signed_in_as), style = MaterialTheme.typography.titleSmall, color = Nana.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(s.email ?: stringResource(R.string.profile_signed_in_as), style = MaterialTheme.typography.bodySmall, color = Nana.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillButton(stringResource(R.string.profile_switch_account), a.onSwitchAccount, primary = false)
                    PillButton(stringResource(R.string.profile_sign_out), a.onSignOut, primary = false)
                }
            }
            AuthState.SignedOut -> {
                Text(stringResource(R.string.profile_guest), style = MaterialTheme.typography.titleSmall, color = Nana.Text)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.profile_guest_body), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
                Spacer(Modifier.height(14.dp))
                GoogleButton(a.onSignIn)
            }
            is AuthState.Unavailable -> {
                Text(stringResource(R.string.profile_guest), style = MaterialTheme.typography.titleSmall, color = Nana.Text)
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.profile_auth_unconfigured), style = MaterialTheme.typography.bodySmall, color = Nana.Muted)
            }
        }
    }
}

/** "Sign in with Google": Google's standard light button (white surface, multicolour G, dark label). */
@Composable
private fun GoogleButton(onClick: () -> Unit) {
    val label = stringResource(R.string.profile_sign_in_google)
    Row(
        Modifier.height(48.dp).clip(CircleShape).background(Color.White).clickable(role = Role.Button, onClick = onClick)
            .padding(start = 14.dp, end = 18.dp).semantics(mergeDescendants = true) { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(20.dp)) {
            val st = Stroke(size.width * 0.2f); val inset = size.width * 0.1f
            val r = androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset); val tl = Offset(inset, inset)
            drawArc(Color(0xFFEA4335), 200f, 100f, false, tl, r, style = st)
            drawArc(Color(0xFFFBBC05), 130f, 70f, false, tl, r, style = st)
            drawArc(Color(0xFF34A853), 45f, 85f, false, tl, r, style = st)
            drawArc(Color(0xFF4285F4), -20f, 65f, false, tl, r, style = st)
            drawLine(Color(0xFF4285F4), Offset(size.width / 2, size.height / 2), Offset(size.width - inset, size.height / 2), st.width)
        }
        Spacer(Modifier.width(10.dp))
        Text(label, color = Color(0xFF1F1F1F), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
    }
}

/**
 * The picker: live preview on top, the 12 supplied avatars (4 columns, 3 on narrow screens), then photo actions.
 * Nothing changes until Save; Cancel or Back restores the previous picture.
 */
@Composable
private fun AvatarPicker(ui: ProfileUi, pendingPhoto: String?, start: AvatarChoice, a: ProfileActions, onDone: () -> Unit) {
    var selection by remember { mutableStateOf<AvatarChoice>(start) }
    LaunchedEffect(pendingPhoto) { if (pendingPhoto != null) selection = AvatarChoice.Photo(pendingPhoto) }
    val cancel = { pendingPhoto?.let { if (ui.avatar != AvatarChoice.Photo(it)) a.onDiscardPhoto(it) }; onDone() }
    BackHandler(onBack = cancel)
    val accent = Nana.Accent
    val currentPhoto = (ui.avatar as? AvatarChoice.Photo)?.file
    val photoTile = pendingPhoto ?: currentPhoto
    BoxWithConstraints(Modifier.fillMaxSize().themedBackground().statusBarsPadding().navigationBarsPadding()) {
        val columns = if (maxWidth < 360.dp) 3 else 4
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(stringResource(R.string.cancel)) { cancel() }
                Text(stringResource(R.string.profile_picture_title), style = MaterialTheme.typography.titleMedium, color = Nana.Text, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                TextButton(stringResource(R.string.save), accent) {
                    pendingPhoto?.let { if (selection != AvatarChoice.Photo(it)) a.onDiscardPhoto(it) }
                    a.onSaveAvatar(selection.takeUnless { it == AvatarChoice.None && ui.signedIn == null && ui.avatar == null }); onDone()
                }
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                ProfileAvatar(ui.name, selection, 112.dp, googlePhoto = ui.googlePhoto)
            }
            LazyVerticalGrid(GridCells.Fixed(columns), Modifier.weight(1f).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(bottom = 16.dp)) {
                items(Avatars.all, key = { it.id }) { p ->
                    val c = AvatarChoice.Preset(p.id)
                    AvatarTile(stringResource(p.label), selection == c, accent, { selection = c }) {
                        Image(ImageBitmap.imageResource(p.drawable), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.Low)
                    }
                }
                if (photoTile != null) item(key = "photo") {
                    val c = AvatarChoice.Photo(photoTile)
                    AvatarTile(stringResource(R.string.profile_your_photo), selection == c, accent, { selection = c }) { ProfileAvatar(ui.name, c, 72.dp) }
                }
                if (ui.googlePhoto != null) item(key = "google") {
                    AvatarTile(stringResource(R.string.profile_use_google_photo), selection == AvatarChoice.Google, accent, { selection = AvatarChoice.Google }) {
                        ProfileAvatar(ui.name, AvatarChoice.Google, 72.dp, googlePhoto = ui.googlePhoto)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(stringResource(R.string.profile_choose_photo), a.onChoosePhoto, primary = false)
                PillButton(stringResource(R.string.profile_remove_picture), { selection = AvatarChoice.None }, primary = false)
            }
        }
    }
}

@Composable
private fun AvatarTile(label: String, selected: Boolean, accent: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    val selectedText = stringResource(R.string.cd_selected)
    Box(
        Modifier.aspectRatio(1f).clip(CircleShape).clickable(role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label; this.selected = selected; if (selected) stateDescription = selectedText },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().padding(4.dp).clip(CircleShape).background(Nana.Raised2)) { content() }
        if (selected) {
            Box(Modifier.fillMaxSize().border(2.dp, accent, CircleShape))
            Box(Modifier.align(Alignment.BottomEnd).size(22.dp).background(accent, CircleShape).border(2.dp, LocalPalette.current.bg, CircleShape),
                contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Check, null, tint = Color.Black, modifier = Modifier.size(14.dp)) }
        }
    }
}

@Composable
private fun TextButton(text: String, color: Color = Nana.Text, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center) { Text(text, color = color, style = MaterialTheme.typography.labelLarge) }
}

/**
 * Circular crop: drag to move, pinch to zoom; the image always covers the circle. Consumes all of its gestures, so it can
 * never navigate. Save hands the visible source rectangle to the caller (saved off the main thread as 512×512).
 */
@Composable
fun PhotoCropper(src: Bitmap, onSave: (RectF) -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onCancel)
    val image = remember(src) { src.asImageBitmap() }
    BoxWithConstraints(modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        val viewportDp = minOf(maxWidth - 48.dp, 340.dp)
        val vp = with(LocalDensity.current) { viewportDp.toPx() }
        val minScale = remember(src, vp) { CropMath.minScale(src.width, src.height, vp) }
        var scale by remember(src, vp) { mutableFloatStateOf(minScale) }
        var ox by remember(src, vp) { mutableFloatStateOf(0f) }
        var oy by remember(src, vp) { mutableFloatStateOf(0f) }
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(stringResource(R.string.cancel), Color.White, onCancel)
                Text(stringResource(R.string.profile_crop_title), style = MaterialTheme.typography.titleMedium, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                TextButton(stringResource(R.string.save), Nana.Accent) { onSave(CropMath.sourceRect(src.width, src.height, vp, scale, ox, oy)) }
            }
            Spacer(Modifier.weight(1f))
            Canvas(
                Modifier.size(viewportDp + 32.dp).pointerInput(src, vp) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(minScale, minScale * 6f)
                        val (cx, cy) = CropMath.clampOffset(src.width, src.height, vp, scale, ox + pan.x, oy + pan.y)
                        ox = cx; oy = cy
                    }
                }.semantics { contentDescription = "Crop" },
            ) {
                val c = Offset(size.width / 2, size.height / 2)
                withTransform({ translate(c.x + ox - src.width * scale / 2, c.y + oy - src.height * scale / 2); scale(scale, scale, Offset.Zero) }) {
                    drawImage(image, filterQuality = FilterQuality.Medium)
                }
                // Dim outside the circle, thin ring on the guide.
                val hole = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, vp / 2)) }
                val outside = Path().apply { addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size)); op(this, hole, PathOperation.Difference) }
                drawPath(outside, Color.Black.copy(alpha = 0.62f))
                drawCircle(Color.White.copy(alpha = 0.8f), vp / 2, c, style = Stroke(1.dp.toPx()))
            }
            Spacer(Modifier.weight(1f))
            PillButton(stringResource(R.string.profile_crop_reset), { scale = minScale; ox = 0f; oy = 0f }, primary = false, modifier = Modifier.padding(bottom = 20.dp))
        }
    }
}
