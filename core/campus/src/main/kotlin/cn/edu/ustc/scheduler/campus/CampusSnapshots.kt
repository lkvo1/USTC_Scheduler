package cn.edu.ustc.scheduler.campus

/** Merge against the latest committed snapshot, inside the repository's account lock. */
object CampusSnapshots {
    fun mergeCampus(current: CampusSnapshot?, incoming: CampusSnapshot): CampusSnapshot = incoming.copy(
        tam = current?.tam,
        tamSyncedAt = current?.tamSyncedAt ?: 0L,
        sources = incoming.sources.filter { it.id != CampusSnapshot.SOURCE_TAM } +
            current?.sources.orEmpty().filter { it.id == CampusSnapshot.SOURCE_TAM },
    )

    fun mergeTam(
        current: CampusSnapshot?,
        result: TamSnapshot?,
        status: SourceStatus,
        syncedAt: Long,
    ): CampusSnapshot {
        require(status.id == CampusSnapshot.SOURCE_TAM)
        require(!status.ok || result != null)
        val latest = current ?: CampusSnapshot(0L, null, emptyList(), emptyList())
        return latest.copy(
            tam = if (status.ok) result else latest.tam,
            tamSyncedAt = if (status.ok) syncedAt else latest.tamSyncedAt,
            sources = latest.sources.filter { it.id != CampusSnapshot.SOURCE_TAM } + status,
        )
    }
}
