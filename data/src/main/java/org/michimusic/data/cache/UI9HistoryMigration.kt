package org.michimusic.data.cache

/** Legacy rows retain an empty owner; never guess their historical provenance. */
internal val ui9HistoryMigrationSql = listOf(
    "ALTER TABLE play_history ADD COLUMN ownerKey TEXT NOT NULL DEFAULT ''",
    "CREATE TABLE play_counts_ui9 (trackId TEXT NOT NULL, playCount INTEGER NOT NULL, lastPlayed INTEGER NOT NULL, ownerKey TEXT NOT NULL DEFAULT '', PRIMARY KEY(trackId, ownerKey))",
    "INSERT INTO play_counts_ui9(trackId, playCount, lastPlayed, ownerKey) SELECT trackId, playCount, lastPlayed, '' FROM play_counts",
    "DROP TABLE play_counts",
    "ALTER TABLE play_counts_ui9 RENAME TO play_counts",
)
