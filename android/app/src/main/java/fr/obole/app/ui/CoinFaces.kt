package fr.obole.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.transformations
import fr.obole.app.R
import fr.obole.app.data.db.ObjectType

/**
 * Les deux faces d'une pièce dans un panneau : vignettes Numista (180 px, cache disque des vignettes). Toucher une
 * face l'ouvre en grand avec la photo originale de Numista (~0,5 Mo), téléchargée seulement à ce moment-là. Rien
 * n'est affiché si la pièce n'a aucune vignette.
 */
@Composable
fun CoinFaces(obverse: String?, reverse: String?, modifier: Modifier = Modifier) {
    val faces = listOfNotNull(
        obverse?.let { it to R.string.obverse },
        reverse?.let { it to R.string.reverse },
    )
    if (faces.isEmpty()) return
    var zoomed by rememberSaveable { mutableStateOf<String?>(null) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally)) {
        faces.forEach { (url, side) ->
            CoinThumb(url, FACE, stringResource(side), Modifier.clickable { zoomed = url })
        }
    }
    zoomed?.let { url -> ImageZoom(url, round = true, original = originalPhoto(url)) { zoomed = null } }
}

/**
 * Image Numista ronde (pièces : le cercle retire le fond blanc des JPEG) ou à coins arrondis (billets, rectangulaires,
 * qu'un cercle couperait). Seul endroit qui en décide.
 */
fun roundImage(objectType: String): Boolean = objectType != ObjectType.BANKNOTE

/**
 * Vignette d'une image Numista (URL) ou d'une de mes photos (fichier), fond gris pendant le chargement ou sans réseau.
 * [round] : voir [roundImage] ; faux : coins arrondis.
 */
@Composable
fun CoinThumb(
    model: Any?,
    size: Dp,
    description: String?,
    modifier: Modifier = Modifier,
    round: Boolean = true,
    scale: ContentScale = ContentScale.Crop,
) {
    AsyncImage(
        model = numistaImage(model, round),
        contentDescription = description,
        contentScale = scale,
        modifier = Modifier.size(size).clip(if (round) CircleShape else RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.surfaceVariant).then(modifier),
    )
}

/**
 * Une image en grand ; la toucher la referme. [round] : découpée en cercle (image Numista d'une pièce), sinon entière
 * (billet, ou ma photo, pas cadrée sur la pièce). [original] (photo Numista originale) recouvre [model] dès qu'il
 * arrive ; sans réseau, ou s'il n'existe pas, [model] (déjà en cache) reste.
 */
@Composable
fun ImageZoom(model: Any, round: Boolean, original: Any? = null, onDismiss: () -> Unit) {
    val scale = if (round) ContentScale.Crop else ContentScale.Fit
    Dialog(onDismissRequest = onDismiss) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).then(if (round) Modifier.clip(CircleShape) else Modifier)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(model = numistaImage(model, round), contentDescription = null, contentScale = scale, modifier = Modifier.fillMaxSize())
            if (original != null) {
                AsyncImage(model = numistaImage(original, round), contentDescription = null, contentScale = scale, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/**
 * Image Numista (URL) d'une pièce, ronde : trou central rendu transparent ([CoinHoleTransformation]). Mes photos
 * (fichiers) et les billets restent tels quels.
 */
@Composable
private fun numistaImage(model: Any?, round: Boolean): Any? =
    if (round && model is String) {
        ImageRequest.Builder(LocalPlatformContext.current).data(model).transformations(CoinHoleTransformation).build()
    } else {
        model
    }

/** Photo Numista en taille originale : « …-180.jpg » → « …-original.jpg » ; null si l'URL n'a pas cette forme. */
internal fun originalPhoto(thumb: String): String? =
    THUMB_SUFFIX.find(thumb)?.let { thumb.replaceRange(it.range, "-original.jpg") }

private val THUMB_SUFFIX = Regex("""-180\.jpg$""")
private val FACE = 120.dp
