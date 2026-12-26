package fr.obole.app.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 3 → 4 (phase A5) :
 * - `euro_types` : types de pièces courantes, déduits des pièces déjà en base (le catalogue n'est rechargé que s'il
 *   change de version) ; un type n'est « retiré » que si toutes ses pièces le sont ;
 * - `items` : les exemplaires sans année passent de série + valeur à `euroTypeKey`, et la table gagne les champs des
 *   autres pièces et billets. Table recréée : DROP COLUMN n'existe pas avant SQLite 3.35 (Android 14) ;
 * - `photos`.
 * SQL repris de app/schemas/.../4.json (Room vérifie le schéma obtenu).
 */
private val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `euro_types` (`key` TEXT NOT NULL, `country` TEXT NOT NULL, `seriesKey` TEXT NOT NULL, " +
                "`cents` INTEGER NOT NULL, `variant` INTEGER NOT NULL, `numistaTypeIds` TEXT NOT NULL, `retired` INTEGER NOT NULL, " +
                "PRIMARY KEY(`key`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_euro_types_country` ON `euro_types` (`country`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_euro_types_seriesKey_cents` ON `euro_types` (`seriesKey`, `cents`)")
        db.execSQL(
            """
            INSERT INTO euro_types (key, country, seriesKey, cents, variant, numistaTypeIds, retired)
            SELECT c.seriesKey || ':' || c.cents, MIN(c.country), c.seriesKey, c.cents, MAX(c.variant),
              COALESCE((SELECT group_concat(n, ',') FROM (
                SELECT DISTINCT d.numistaTypeId AS n FROM euro_coins d
                WHERE d.kind = 'regular' AND d.seriesKey = c.seriesKey AND d.cents = c.cents AND d.numistaTypeId IS NOT NULL
                ORDER BY n)), ''),
              MIN(c.retired)
            FROM euro_coins c WHERE c.kind = 'regular' AND c.seriesKey IS NOT NULL
            GROUP BY c.seriesKey, c.cents
            """.trimIndent(),
        )

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `items_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `quantity` INTEGER NOT NULL, " +
                "`euroCoinId` INTEGER, `mintMark` TEXT, `euroTypeKey` TEXT, `objectType` TEXT NOT NULL DEFAULT 'coin', " +
                "`country` TEXT, `issuerCode` TEXT, `denomination` TEXT, `currency` TEXT, `year` INTEGER, `numistaId` INTEGER, " +
                "`numistaTitle` TEXT, `numistaUrl` TEXT, `obverseThumb` TEXT, `reverseThumb` TEXT, `condition` TEXT, " +
                "`acquiredDate` TEXT, `acquiredPrice` REAL, `estimatedValue` REAL, `storageLocation` TEXT, `notes` TEXT, " +
                "`tags` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`euroCoinId`) REFERENCES `euro_coins`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
        )
        db.execSQL(
            """
            INSERT INTO items_new (id, quantity, euroCoinId, mintMark, euroTypeKey, notes, createdAt, updatedAt)
            SELECT id, quantity, euroCoinId, mintMark,
              CASE WHEN euroCoinId IS NULL AND euroSeriesKey IS NOT NULL THEN euroSeriesKey || ':' || cents END,
              notes, createdAt, updatedAt
            FROM items
            """.trimIndent(),
        )
        db.execSQL("DROP TABLE items")
        db.execSQL("ALTER TABLE items_new RENAME TO items")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_euroCoinId` ON `items` (`euroCoinId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_euroTypeKey` ON `items` (`euroTypeKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_objectType` ON `items` (`objectType`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_numistaId` ON `items` (`numistaId`)")

        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `photos` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `itemId` INTEGER NOT NULL, " +
                "`side` TEXT NOT NULL, `path` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`itemId`) REFERENCES `items`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_photos_itemId_side` ON `photos` (`itemId`, `side`)")
    }
}

/**
 * 6 → 7 : poids, diamètre et métal passent des objets (`items`) à leur fiche Numista (`numista_specs`, une ligne par
 * fiche) : ce sont des données de la fiche, pas de l'exemplaire. Les caractéristiques déjà lues sont gardées. Table
 * `items` recréée (comme en 3 → 4) ; ses photos, effacées en cascade si les clés étrangères sont actives, sont
 * remises telles quelles. SQL repris de app/schemas/.../7.json.
 */
private val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `numista_specs` (`typeId` INTEGER NOT NULL, `weight` REAL, `diameter` REAL, " +
                "`composition` TEXT, `fetchedAt` INTEGER NOT NULL, PRIMARY KEY(`typeId`))",
        )
        db.execSQL(
            """
            INSERT OR IGNORE INTO numista_specs (typeId, weight, diameter, composition, fetchedAt)
            SELECT numistaId, weight, diameter, composition, specsAt FROM items
            WHERE numistaId IS NOT NULL AND specsAt IS NOT NULL ORDER BY specsAt DESC
            """.trimIndent(),
        )

        db.execSQL("CREATE TEMP TABLE photos_keep AS SELECT * FROM photos")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `items_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `quantity` INTEGER NOT NULL, " +
                "`euroCoinId` INTEGER, `mintMark` TEXT, `euroTypeKey` TEXT, `objectType` TEXT NOT NULL DEFAULT 'coin', " +
                "`country` TEXT, `issuerCode` TEXT, `denomination` TEXT, `currency` TEXT, `year` INTEGER, `numistaId` INTEGER, " +
                "`numistaTitle` TEXT, `numistaUrl` TEXT, `obverseThumb` TEXT, `reverseThumb` TEXT, `condition` TEXT, " +
                "`acquiredDate` TEXT, `acquiredPrice` REAL, `estimatedValue` REAL, `storageLocation` TEXT, `notes` TEXT, " +
                "`tags` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                "FOREIGN KEY(`euroCoinId`) REFERENCES `euro_coins`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION )",
        )
        val columns = "id, quantity, euroCoinId, mintMark, euroTypeKey, objectType, country, issuerCode, denomination, " +
            "currency, year, numistaId, numistaTitle, numistaUrl, obverseThumb, reverseThumb, condition, acquiredDate, " +
            "acquiredPrice, estimatedValue, storageLocation, notes, tags, createdAt, updatedAt"
        db.execSQL("INSERT INTO items_new ($columns) SELECT $columns FROM items")
        db.execSQL("DROP TABLE items")
        db.execSQL("ALTER TABLE items_new RENAME TO items")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_euroCoinId` ON `items` (`euroCoinId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_euroTypeKey` ON `items` (`euroTypeKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_objectType` ON `items` (`objectType`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_items_numistaId` ON `items` (`numistaId`)")
        db.execSQL("INSERT OR IGNORE INTO photos SELECT * FROM photos_keep")
        db.execSQL("DROP TABLE photos_keep")
    }
}

/** Migrations écrites à la main (les autres sont des AutoMigration, déclarées dans OboleDatabase). */
val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_3_4, MIGRATION_6_7)
