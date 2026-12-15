package fr.obole.app.data.backup

/** Rappel discret : une collection non vide jamais sauvegardée, ou dont la dernière sauvegarde a plus de 30 jours. */
fun backupDue(lastBackup: Long?, items: Int, now: Long): Boolean =
    items > 0 && (lastBackup == null || now - lastBackup > REMINDER_DAYS * DAY_MS)

/** Jours écoulés depuis la dernière sauvegarde (arrondi à l'inférieur). */
fun daysSince(lastBackup: Long, now: Long): Long = ((now - lastBackup) / DAY_MS).coerceAtLeast(0)

const val REMINDER_DAYS = 30L
private const val DAY_MS = 24L * 3600 * 1000
