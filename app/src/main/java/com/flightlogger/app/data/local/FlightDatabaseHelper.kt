package com.flightlogger.app.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class FlightDatabaseHelper(context: Context) : SQLiteOpenHelper(
    context,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_FLIGHTS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source TEXT NOT NULL,
                is_civ_registered INTEGER NOT NULL DEFAULT 0,
                created_at_millis INTEGER NOT NULL,
                civ_registered_at TEXT,
                flight_date TEXT NOT NULL,
                aircraft_reg TEXT NOT NULL,
                aircraft_reg_norm TEXT NOT NULL,
                aircraft_model TEXT NOT NULL,
                aircraft_manufacturer TEXT,
                aircraft_serial TEXT,
                aircraft_category TEXT,
                habilitacao TEXT,
                logbook_number TEXT,
                logbook_page TEXT,
                logbook_line_number INTEGER,
                natureza TEXT,
                tpx TEXT,
                experimental TEXT,
                origin_icao TEXT NOT NULL,
                destination_icao TEXT NOT NULL,
                engine_start_utc TEXT,
                takeoff_utc TEXT,
                landing_utc TEXT,
                engine_cutoff_utc TEXT,
                day_minutes INTEGER,
                day_decimal REAL,
                day_origin_format TEXT NOT NULL,
                night_minutes INTEGER,
                night_decimal REAL,
                night_origin_format TEXT NOT NULL,
                vfr_minutes INTEGER,
                vfr_decimal REAL,
                vfr_origin_format TEXT NOT NULL,
                ifr_real_minutes INTEGER,
                ifr_real_decimal REAL,
                ifr_real_origin_format TEXT NOT NULL,
                ifr_hood_minutes INTEGER,
                ifr_hood_decimal REAL,
                ifr_hood_origin_format TEXT NOT NULL,
                total_minutes INTEGER,
                total_decimal REAL,
                total_origin_format TEXT NOT NULL,
                nav_minutes INTEGER,
                nav_decimal REAL,
                nav_origin_format TEXT NOT NULL,
                sim_minutes INTEGER,
                sim_decimal REAL,
                sim_origin_format TEXT NOT NULL,
                role_name TEXT NOT NULL,
                pilot_canac TEXT,
                is_other_canac_flight INTEGER NOT NULL DEFAULT 0,
                participating_pilot TEXT,
                landings INTEGER NOT NULL DEFAULT 1,
                cycles INTEGER,
                fuel_total TEXT,
                pob INTEGER,
                cargo TEXT,
                nav_miles REAL,
                observations TEXT,
                occurrences_note TEXT,
                initial_rule TEXT NOT NULL DEFAULT 'VFR',
                rule_transitions_json TEXT,
                maint_next_type TEXT,
                maint_next_at_hours REAL,
                maint_remaining_hours REAL,
                photo_uri TEXT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_flights_date ON $TABLE_FLIGHTS(flight_date)")
        db.execSQL("CREATE INDEX idx_flights_reg_norm ON $TABLE_FLIGHTS(aircraft_reg_norm)")
        db.execSQL("CREATE INDEX idx_flights_civ ON $TABLE_FLIGHTS(is_civ_registered)")

        db.execSQL(
            """
            CREATE TABLE $TABLE_SETTINGS (
                setting_key TEXT PRIMARY KEY,
                setting_value TEXT NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE $TABLE_DECEA_CACHE (
                icao TEXT NOT NULL,
                date_iso TEXT NOT NULL,
                sunrise_utc TEXT,
                sunset_utc TEXT,
                lat REAL,
                lng REAL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (icao, date_iso)
            )
            """.trimIndent()
        )

        createVorChecksTable(db)
    }

    private fun createVorChecksTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_VOR_CHECKS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                aircraft_reg TEXT NOT NULL,
                aircraft_reg_norm TEXT NOT NULL,
                check_date TEXT NOT NULL,
                expiration_date TEXT NOT NULL,
                is_approved_ifr INTEGER NOT NULL,
                details TEXT,
                created_at_millis INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_vor_checks_reg ON $TABLE_VOR_CHECKS(aircraft_reg_norm, check_date)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE $TABLE_FLIGHTS ADD COLUMN logbook_line_number INTEGER")
        }
        if (oldVersion < 3) {
            createVorChecksTable(db)
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE $TABLE_FLIGHTS ADD COLUMN is_other_canac_flight INTEGER NOT NULL DEFAULT 0")
        }
    }

    companion object {
        const val DATABASE_NAME = "flight_logger.db"
        const val DATABASE_VERSION = 4

        const val TABLE_FLIGHTS = "flights"
        const val TABLE_SETTINGS = "settings"
        const val TABLE_DECEA_CACHE = "decea_cache"
        const val TABLE_VOR_CHECKS = "vor_checks"
    }
}
