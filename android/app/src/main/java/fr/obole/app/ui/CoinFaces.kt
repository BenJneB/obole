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
import fr.obole.app.R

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
    zoomed?.let { url -> FaceDialog(url) { zoomed = null } }
}

/** Vignette ronde d'une pièce, fond gris pendant le chargement ou sans réseau. */
@Composable
fun CoinThumb(url: String?, size: Dp, description: String?, modifier: Modifier = Modifier) {
    AsyncImage(
        model = url,
        contentDescription = description,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant).then(modifier),
    )
}

@Composable
private fun FaceDialog(thumb: String, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        // Découpée en cercle comme les vignettes : les photos Numista sont des carrés à fond blanc
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(CircleShape).clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            // La vignette (déjà en cache) s'affiche tout de suite ; l'original la recouvre dès qu'il arrive. Sans
            // réseau, ou si Numista n'a pas d'original, la vignette reste.
            AsyncImage(model = thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            AsyncImage(
                model = originalPhoto(thumb),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** Photo Numista en taille originale : « …-180.jpg » → « …-original.jpg » ; null si l'URL n'a pas cette forme. */
internal fun originalPhoto(thumb: String): String? =
    THUMB_SUFFIX.find(thumb)?.let { thumb.replaceRange(it.range, "-original.jpg") }

private val THUMB_SUFFIX = Regex("""-180\.jpg$""")
private val FACE = 120.dp
