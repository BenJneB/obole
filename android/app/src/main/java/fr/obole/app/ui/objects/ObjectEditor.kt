package fr.obole.app.ui.objects

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.obole.app.R
import fr.obole.app.appContainer
import fr.obole.app.data.db.Condition
import fr.obole.app.data.db.ObjectType
import fr.obole.app.data.db.PhotoSide
import fr.obole.app.data.objects.DraftField
import fr.obole.app.data.objects.ObjectDraft
import fr.obole.app.data.objects.specsLabel
import fr.obole.app.data.objects.normalizeTags
import fr.obole.app.data.objects.splitTags
import fr.obole.app.ui.CoinThumb
import fr.obole.app.ui.ImageZoom
import fr.obole.app.ui.originalPhoto
import fr.obole.app.ui.roundImage
import fr.obole.app.ui.euro.QuantityRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate

/**
 * Fiche d'un objet (autre pièce ou billet) : photos avers / revers (appareil photo ou galerie), fiche Numista,
 * champs d'Obole v1, tags. Rien n'est écrit en base avant « Enregistrer » ; les photos prises sont déjà des
 * fichiers, effacés si la saisie est abandonnée.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ObjectEditor(
    draft: ObjectDraft,
    initial: ObjectDraft,
    original: Map<String, String>,
    onChange: (ObjectDraft) -> Unit,
    /** [done] : fiche enregistrée ou supprimée ; false si la saisie est abandonnée. */
    onClose: (done: Boolean) -> Unit,
) {
    val context = LocalContext.current
    val container = context.appContainer
    val repo = container.objects
    val scope = rememberCoroutineScope()
    // Les retours d'appareil photo arrivent plus tard : ils doivent voir la fiche du moment
    val current by rememberUpdatedState(draft)
    val change by rememberUpdatedState(onChange)
    var pendingSide by rememberSaveable { mutableStateOf<String?>(null) }
    // Ressource du message et son argument (texte résolu à l'affichage : suit la langue et la configuration)
    var photoError by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val tags by remember(draft.objectType) { repo.tags(draft.objectType) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val errors = draft.errors()

    fun setPhoto(side: String, path: String?) {
        // Une photo prise pendant cette saisie et remplacée ne sert plus à rien
        current.photos[side]?.takeIf { it != path && it !in original.values }?.let(container.photos::delete)
        change(current.copy(photos = if (path == null) current.photos - side else current.photos + (side to path)))
    }

    fun importPhoto(side: String, open: () -> InputStream?, done: () -> Unit = {}) {
        scope.launch {
            try {
                setPhoto(side, withContext(Dispatchers.IO) { container.photos.save(open) })
                photoError = null
            } catch (e: IOException) {
                photoError = R.string.photo_error to e.message.orEmpty()
            } finally {
                done()
            }
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val side = pendingSide
        pendingSide = null
        if (ok && side != null) {
            val file = container.photos.captureFile()
            // Prise de vue pleine taille (plusieurs Mo) : effacée une fois la photo réduite enregistrée
            importPhoto(side, open = { file.inputStream() }, done = { file.delete() })
        } else {
            container.photos.captureFile().delete()
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val side = pendingSide
        pendingSide = null
        if (uri != null && side != null) importPhoto(side, open = { context.contentResolver.openInputStream(uri) })
    }

    fun close(save: Boolean) {
        scope.launch {
            if (save) repo.save(current, original) else repo.discard(current, original)
            onClose(save)
        }
    }

    BackHandler { if (draft == initial) close(save = false) else confirmDiscard = true }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { if (draft == initial) close(save = false) else confirmDiscard = true }) { Text(stringResource(R.string.cancel)) }
            Text(
                stringResource(
                    when {
                        draft.id != 0L -> R.string.edit_object
                        draft.objectType == ObjectType.BANKNOTE -> R.string.new_banknote
                        else -> R.string.new_coin
                    },
                ),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { close(save = true) }, enabled = errors.isEmpty()) { Text(stringResource(R.string.save)) }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for ((side, label, thumb) in listOf(
                Triple(PhotoSide.OBVERSE, R.string.obverse, draft.obverseThumb),
                Triple(PhotoSide.REVERSE, R.string.reverse, draft.reverseThumb),
            )) {
                PhotoSlot(
                    label = label,
                    path = draft.photos[side],
                    thumb = thumb,
                    round = roundImage(draft.objectType),
                    modifier = Modifier.weight(1f),
                    onCamera = {
                        pendingSide = side
                        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", container.photos.captureFile())
                        try {
                            camera.launch(uri)
                        } catch (_: ActivityNotFoundException) {
                            pendingSide = null
                            photoError = R.string.no_camera to ""
                        }
                    },
                    onGallery = {
                        pendingSide = side
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onRemove = { setPhoto(side, null) },
                )
            }
        }
        photoError?.let { (message, arg) -> Text(stringResource(message, arg), color = MaterialTheme.colorScheme.error) }

        draft.numistaId?.let { id ->
            Column {
                draft.numistaTitle?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Numista N# $id", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                    val uriHandler = LocalUriHandler.current
                    draft.numistaUrl?.let { url -> TextButton(onClick = { uriHandler.openUri(url) }) { Text(stringResource(R.string.open_numista)) } }
                }
                draft.specs?.let { specsLabel(it.weight, it.diameter, it.composition) }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        QuantityRow(stringResource(R.string.quantity), draft.quantity) { delta ->
            onChange(draft.copy(quantity = (draft.quantity + delta).coerceAtLeast(1)))
        }
        Field(draft.country, R.string.field_country, Modifier.fillMaxWidth()) { onChange(draft.copy(country = it)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(draft.denomination, R.string.field_denomination, Modifier.weight(1f)) { onChange(draft.copy(denomination = it)) }
            Field(draft.currency, R.string.field_currency, Modifier.weight(1f)) { onChange(draft.copy(currency = it)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(draft.year, R.string.field_year, Modifier.weight(1f), DraftField.Year in errors, KeyboardType.Number) { onChange(draft.copy(year = it)) }
            if (draft.objectType == ObjectType.COIN) {
                Field(draft.mintMark, R.string.field_mint, Modifier.weight(1f)) { onChange(draft.copy(mintMark = it)) }
            }
        }

        Text(stringResource(R.string.condition), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Condition.entries.forEach { condition ->
                val selected = draft.condition == condition.name
                FilterChip(
                    selected = selected,
                    onClick = { onChange(draft.copy(condition = if (selected) null else condition.name)) },
                    label = { Text(condition.name) },
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(draft.acquiredDate, R.string.field_acquired_date, Modifier.weight(1f), DraftField.AcquiredDate in errors) {
                onChange(draft.copy(acquiredDate = it))
            }
            OutlinedButton(onClick = { onChange(draft.copy(acquiredDate = LocalDate.now().toString())) }) { Text(stringResource(R.string.today)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(draft.acquiredPrice, R.string.field_acquired_price, Modifier.weight(1f), DraftField.AcquiredPrice in errors, KeyboardType.Decimal) {
                onChange(draft.copy(acquiredPrice = it))
            }
            Field(draft.estimatedValue, R.string.field_estimated_value, Modifier.weight(1f), DraftField.EstimatedValue in errors, KeyboardType.Decimal) {
                onChange(draft.copy(estimatedValue = it))
            }
        }
        Field(draft.storageLocation, R.string.field_location, Modifier.fillMaxWidth()) { onChange(draft.copy(storageLocation = it)) }

        Field(draft.tags, R.string.field_tags, Modifier.fillMaxWidth()) { onChange(draft.copy(tags = it)) }
        val chosen = splitTags(normalizeTags(draft.tags)).map { it.lowercase() }.toSet()
        val suggestions = tags.filter { it.lowercase() !in chosen }
        if (suggestions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                suggestions.forEach { tag ->
                    AssistChip(onClick = { onChange(draft.copy(tags = normalizeTags("${draft.tags},$tag").orEmpty())) }, label = { Text("+ $tag") })
                }
            }
        }
        OutlinedTextField(
            value = draft.notes,
            onValueChange = { onChange(draft.copy(notes = it)) },
            label = { Text(stringResource(R.string.notes)) },
            minLines = 2,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )

        if (draft.id != 0L) {
            HorizontalDivider()
            TextButton(onClick = { confirmDelete = true }) { Text(stringResource(R.string.delete_object), color = MaterialTheme.colorScheme.error) }
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            text = { Text(stringResource(R.string.discard_question)) },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; close(save = false) }) { Text(stringResource(R.string.discard)) } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.keep_editing)) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            text = { Text(stringResource(R.string.delete_question)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        repo.discard(current, original)
                        repo.delete(current.id)
                        onClose(true)
                    }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**
 * Un côté : ma photo, sinon l'image Numista de la fiche ; la toucher l'agrandit (photo originale pour Numista).
 * Prendre / choisir / retirer une photo.
 */
@Composable
private fun PhotoSlot(
    @StringRes label: Int,
    path: String?,
    thumb: String?,
    round: Boolean,
    modifier: Modifier,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onRemove: () -> Unit,
) {
    val photos = LocalContext.current.appContainer.photos
    var zoomed by rememberSaveable { mutableStateOf(false) }
    // Ma photo, sinon l'image Numista de la fiche : ronde pour une pièce (voir roundImage), jamais ma photo
    val model: Any? = path?.let(photos::file) ?: thumb
    val numista = path == null && thumb != null
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (model != null) {
            CoinThumb(
                model,
                PHOTO,
                stringResource(label),
                Modifier.clickable { zoomed = true },
                round = round && numista,
                // Billet Numista : entier ; ma photo, une pièce : remplit le cadre
                scale = if (numista && !round) ContentScale.Fit else ContentScale.Crop,
            )
            Text(
                if (numista) stringResource(R.string.numista_image, stringResource(label)) else stringResource(label),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Box(
                Modifier.size(PHOTO).clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Row {
            TextButton(onClick = onCamera) { Text(stringResource(R.string.take_photo)) }
            TextButton(onClick = onGallery) { Text(stringResource(R.string.pick_photo)) }
        }
        if (path != null) TextButton(onClick = onRemove) { Text(stringResource(R.string.remove_photo)) }
    }
    if (zoomed && model != null) {
        ImageZoom(model, round && numista, original = thumb?.takeIf { numista }?.let(::originalPhoto)) { zoomed = false }
    }
}

@Composable
private fun Field(
    value: String,
    @StringRes label: Int,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    onValue: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValue,
        label = { Text(stringResource(label)) },
        isError = error,
        supportingText = if (error) ({ Text(stringResource(R.string.invalid_value)) }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = if (keyboard == KeyboardType.Text) KeyboardCapitalization.Sentences else KeyboardCapitalization.None),
        modifier = modifier,
    )
}

private val PHOTO = 132.dp
