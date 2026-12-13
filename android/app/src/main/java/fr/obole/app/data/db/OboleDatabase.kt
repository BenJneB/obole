package fr.obole.app.data.db

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Base de l'appli. Version 1 (A1) : catalogue euro. Version 2 (A2) : ma collection (`items`), suivi de l'import
 * Eurik, alias des pays. Version 3 (A3) : état et notes des pièces (`coin_notes`).
 * Les versions suivantes (photos en A5...) migrent à partir des schémas versionnés dans
 * app/schemas : jamais de perte de données à la mise à jour de l'appli.
 */
@Database(
    entities = [
        CatalogInfo::class, CountryEntity::class, SeriesEntity::class, CoinEntity::class, MintEntity::class,
        ItemEntity::class, EurikImportEntity::class, CoinNoteEntity::class,
    ],
    version = 3,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class OboleDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao
    abstract fun collectionDao(): CollectionDao

    companion object {
        fun create(context: Context): OboleDatabase =
            Room.databaseBuilder(context, OboleDatabase::class.java, DATABASE_NAME).build()

        const val DATABASE_NAME = "obole.db"
    }
}
