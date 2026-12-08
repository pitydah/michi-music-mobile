package org.michimusic.mobile.ui.screens
import org.michimusic.core.models.*
import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.mobile.playback.ui9ActionFileEvidence
import org.junit.Assert.*
import org.junit.Test
class UI9HomeHeroProducerTest {
 private val a=Track("a","A",album="Album A",filepath="content://ui9/a",size=10L)
 private val b=Track("b","B",album="Album B",filepath="content://ui9/b",size=20L)
 private val c=b.copy(id="c",title="C",filepath="content://ui9/c")
 private val album=LocalMediaRepository.LocalAlbum(Album("B","Album B"),listOf(b,c))
 @Test fun exactVectorCaptured(){val items=buildHomeHeroItems(listOf(a,b,c),listOf(album),emptyList(),emptySet(),null);val observed=items.single{it.kind==HomeHeroKind.ALBUM};assertEquals(listOf(b,c).map(::ui9ActionFileEvidence),observed.trackEvidence);assertEquals(listOf(b,c),ui9HomeHeroAlbumQueue(observed,listOf(c,b,a)))}
 @Test fun incompleteAlbumIsNotAdvertised(){val items=buildHomeHeroItems(listOf(a,b,c.copy(size=30L)),listOf(album),emptyList(),emptySet(),null);assertFalse(items.any{it.kind==HomeHeroKind.ALBUM})}
 @Test fun ambiguousFeaturedAndPlaylistAreNotPublished(){val p=Playlist("p","P",listOf("b"),1,"first");val items=buildHomeHeroItems(listOf(a,a.copy(sourceId="other"),b),emptyList(),listOf(p,p.copy(sourceId="other")),emptySet(),null);assertEquals("b",items.single().sourceId)}
}
