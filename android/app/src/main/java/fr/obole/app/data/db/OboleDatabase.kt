package fr.obole.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Base de l'appli. Version 1 (A1) : catalogue euro.
 * Les versions suivantes (ma collection en A2, photos en A5...) migrent à partir des schémas versionnés dans
 * app/schemas : jamais de perte de données à la mise à jour de l'appli.
 */
@Database(
    entities = [CatalogInfo::class, CountryEntity::class, SeriesEntity::class, CoinEntity::class, MintEntity::class],
    version = 1,
)
abstract class OboleDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao

    companion object {
        fun create(context: Context): OboleDatabase =
            Room.databaseBuilder(context, OboleDatabase::class.java, DATABASE_NAME).build()

        const val DATABASE_NAME = "obole.db"
    }
}
