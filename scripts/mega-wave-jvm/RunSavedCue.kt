package org.michimusic.player.wave2
import java.security.MessageDigest
fun main() {
    var n=0
    fun test(name:String, f:()->Unit){f();n++;println("PASS saved CUE $name")}
    val text="""FILE "a.flac" WAVE
  TRACK 01 AUDIO
    INDEX 01 00:00:00
FILE "b.flac" WAVE
  TRACK 02 AUDIO
    INDEX 01 00:00:00
  TRACK 03 AUDIO
    INDEX 01 00:01:00
"""
    fun stamp(name:String, id:String)=Wave2SavedCueProgram.FileStamp(
        Wave2CueImportPolicy.AuthorizedDocument(name,id,"library","content://provider/tree/root/document/$id",3000),
        Wave2CueImportPolicy.DocumentIdentity("provider",id),"root",12345,54321)
    val a=stamp("a.flac","a");val b=stamp("b.flac","b")
    val def=Wave2SavedCueProgram.Definition(text,listOf(a,b))
    val bytes=checkNotNull(Wave2SavedCueProgram.encode(def))
    val original=checkNotNull(Wave2SavedCueProgram.validate(def))
    fun checkCurrent(current:List<Wave2SavedCueProgram.FileStamp>, source:String="library", authority:String="provider", tree:String="root")=
        Wave2SavedCueProgram.revalidate(def,current,source,authority,tree)
    test("persistent round trip retains clip IDs and timings") { val d=checkNotNull(Wave2SavedCueProgram.decode(bytes));check(d==def);check(Wave2SavedCueProgram.validate(d)==original);check(original.segments.size==3) }
    test("deterministic serialization independent of file order") {check(bytes.contentEquals(Wave2SavedCueProgram.encode(def.copy(files=listOf(b,a)))!!));check(checkCurrent(listOf(b,a))==original)}
    test("stable source and exact current stamps") { check(checkCurrent(listOf(a,b))==original) }
    test("corrupted payload rejected") {val bad=bytes.copyOf();bad[16]=(bad[16].toInt() xor 1).toByte();check(Wave2SavedCueProgram.decode(bad)==null)}
    test("truncation rejected") { for(i in listOf(0,20,bytes.size-1))check(Wave2SavedCueProgram.decode(bytes.copyOf(i))==null) }
    test("trailing bytes rejected even with fresh digest") {val body=bytes.copyOf(bytes.size-32)+byteArrayOf(0);check(Wave2SavedCueProgram.decode(body+MessageDigest.getInstance("SHA-256").digest(body))==null)}
    test("oversize rejected") {check(Wave2SavedCueProgram.decode(ByteArray(Wave2SavedCueProgram.MAX_BYTES+1))==null)}
    test("missing read stamp rejects complete program") {check(checkCurrent(listOf(a))==null)}
    test("different source rejected") {check(checkCurrent(listOf(a,b),source="another")==null)}
    test("different tree rejected") {check(checkCurrent(listOf(a,b),tree="new")==null)}
    test("different provider rejected") {check(checkCurrent(listOf(a,b),authority="other")==null)}
    test("modified source rejected") {check(checkCurrent(listOf(a,b.copy(modifiedMs=54322)))==null)}
    test("changed size rejected") {check(checkCurrent(listOf(a,b.copy(size=12346)))==null)}
    test("changed indexed duration rejected") {check(checkCurrent(listOf(a,b.copy(document=b.document.copy(durationMs=3001))))==null)}
    test("changed canonical URI rejected") {check(checkCurrent(listOf(a,b.copy(document=b.document.copy(contentUri="content://provider/tree/root/document/other"))))==null)}
    test("alias duplicate document rejected") {check(Wave2SavedCueProgram.encode(def.copy(files=listOf(a,b.copy(identity=a.identity))))==null)}
    test("virtual ID cannot be persisted") {check(Wave2SavedCueProgram.encode(def.copy(files=listOf(a,b.copy(document=b.document.copy(trackId="cue-v1-fake")))))==null)}
    test("unknown modification timestamp rejects saving") {check(Wave2SavedCueProgram.encode(def.copy(files=listOf(a,b.copy(modifiedMs=0))))==null)}
    test("mixed roots rejected") {check(Wave2SavedCueProgram.encode(def.copy(files=listOf(a,b.copy(treeId="other"))))==null)}
    test("CUE mapping must remain exact") {check(Wave2SavedCueProgram.encode(def.copy(cueText=text.replace("b.flac","missing.flac")))==null)}
    test("oversized text rejected") {check(Wave2SavedCueProgram.encode(def.copy(cueText="x".repeat(256001)))==null)}
    test("malformed length rejected even with valid digest") {val body=bytes.copyOf(bytes.size-32);body[4]=127.toByte();check(Wave2SavedCueProgram.decode(body+MessageDigest.getInstance("SHA-256").digest(body))==null)}
    println("SAVED_CUE $n/$n PASS")
}
