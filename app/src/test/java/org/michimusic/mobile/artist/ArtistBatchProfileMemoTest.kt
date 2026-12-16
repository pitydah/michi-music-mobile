package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchProfileMemoTest {
    private val id="bd6d4f63-5cd0-4d78-a292-167997794c21"
    private val profile=ArtistExternalProfile(id,"A",biography="Bio")
    private val saved=PersistedArtistProfile(profile,false,"assoc")
    @Test fun onlySuccessfulReadbackCanPopulateMemo() {
        val memo=ArtistBatchProfileMemo()
        for (bad in listOf(saved.copy(stale=true),saved.copy(profilePersisted=false),saved.copy(needsConfirmation=true),saved.copy(unboundAlbumIds=listOf("a")),saved.copy(associationGroupKey=null),saved.copy(profile=profile.copy(biography="Other")))) {
            memo.remember(id,profile,bad);assertNull(memo.get(id))
        }
        memo.remember(id,profile,saved);assertEquals(profile,memo.get(id))
    }
    @Test fun missingBiographyIsNotNegativeCached() {
        val memo=ArtistBatchProfileMemo();val partial=profile.copy(biography=null)
        memo.remember(id,partial,saved.copy(profile=partial));assertNull(memo.get(id))
    }
    @Test fun foreignOrNoncanonicalMbidIsRejected() {
        val memo=ArtistBatchProfileMemo();memo.remember(id.uppercase(),profile,saved);assertNull(memo.get(id.uppercase()));assertNull(memo.get(id))
        val other="0b8f1d56-75d5-4b34-a216-004f4c4b5720";memo.remember(other,profile,saved);assertNull(memo.get(other))
    }
    @Test fun memoDoesNotSurviveNewPage() {val memo=ArtistBatchProfileMemo();memo.remember(id,profile,saved);assertNull(ArtistBatchProfileMemo().get(id))}
    @Test fun boundedByAdmittedPageSize() {
        val memo=ArtistBatchProfileMemo()
        val ids=(1..17).map { "00000000-0000-4000-8000-%012d".format(java.util.Locale.ROOT,it) }
        for (i in ids) {val p=profile.copy(mbid=i);memo.remember(i,p,saved.copy(profile=p))}
        assertEquals(16,ids.count{memo.get(it)!=null});assertNull(memo.get(ids.last()))
    }
}
