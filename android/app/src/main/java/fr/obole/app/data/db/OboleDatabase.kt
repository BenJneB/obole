package fr.obole.app.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Base de l'appli. Version 1 (A1) : catalogue euro. Version 2 (A2) : ma collection (`items`), suivi de l'import
 * Eurik, alias des pays. Version 3 (A3) : état et notes des pièces (`coin_notes`). Version 4 (A5) : types de
 * pièces courantes (`euro_types`), autres pièces et billets (champs de `items`), photos. Version 5 (A7) : synchro
 * Numista (`numista_links`, `numista_issues`). Version 6 : poids, diamètre et métal des objets (`items`) ; version 7 : déplacés par fiche Numista
 * (`numista_specs`). Version 8 : cache des recherches et des fiches Numista (`numista_cache`).
 * Chaque version migre à partir des schémas versionnés dans app/schemas : jamais de perte de données à la mise à
 * jour de l'appli.
 */
@Database(
    entities = [
        CatalogInfo::class, CountryEntity::class, SeriesEntity::class, CoinEntity::class, MintEntity::class,
        ItemEntity::class, EurikImportEntity::class, CoinNoteEntity::class, EuroTypeEntity::class, PhotoEntity::class,
        NumistaLinkEntity::class, NumistaIssuesEntity::class, NumistaSpecsEntity::class,
        NumistaCacheEntity::class,
    ],
    version = 8,
    autoMigrations = [
        AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6), AutoMigration(from = 7, to = 8),
    ],
)
abstract class OboleDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao
    abstract fun collectionDao(): CollectionDao
    abstract fun objectDao(): ObjectDao
    abstract fun exportDao(): ExportDao
    abstract fun numistaDao(): NumistaDao

    companion object {
        fun create(context: Context): OboleDatabase =
            Room.databaseBuilder(context, OboleDatabase::class.java, DATABASE_NAME).addMigrations(*MIGRATIONS).build()

        const val DATABASE_NAME = "obole.db"
    }
}
