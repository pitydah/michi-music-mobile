import org.michimusic.player.PipelineBitDepthIntegrity as State
import org.michimusic.player.SignalTruthE2eIntegrityAuditor as Auditor

fun main() {
    var count = 0
    fun expect(src:Int?, dec:Int?, out:Int?, decFloat:Boolean=false, outFloat:Boolean=false,
        sourceFloat:Boolean=false, state:State) {
        val r = Auditor.evaluateBitDepthIntegrity(src,dec,out,outFloat,decFloat,sourceFloat)
        check(r.first == state) { "$src/$dec/$out/$decFloat/$outFloat: $r expected $state" }
        count++
    }
    for (b in listOf(8,16,24,32)) expect(b,b,b,state=State.PRESERVED_OR_PROMOTED_LOSSLESS)
    expect(24,16,32,state=State.TRUNCATED_BY_PLAYER_PIPELINE)
    expect(32,24,32,state=State.TRUNCATED_BY_PLAYER_PIPELINE)
    expect(32,32,16,state=State.TRUNCATED_BY_PLAYER_PIPELINE)
    expect(32,16,8,state=State.TRUNCATED_BY_PLAYER_PIPELINE)
    expect(32,32,32,decFloat=true,state=State.FLOAT32_QUANTIZES_INT32_MANTISSA)
    expect(32,32,32,outFloat=true,state=State.FLOAT32_QUANTIZES_INT32_MANTISSA)
    expect(32,32,32,decFloat=true,outFloat=true,state=State.FLOAT32_QUANTIZES_INT32_MANTISSA)
    expect(32,32,32,decFloat=true,outFloat=true,sourceFloat=true,state=State.PRESERVED_OR_PROMOTED_LOSSLESS)
    expect(24,32,32,decFloat=true,outFloat=true,state=State.PRESERVED_OR_PROMOTED_LOSSLESS)
    expect(32,null,32,state=State.UNOBSERVED)
    expect(32,32,null,state=State.UNOBSERVED)
    expect(null,32,32,state=State.UNOBSERVED)
    expect(0,32,32,state=State.UNOBSERVED)
    expect(24,16,null,state=State.TRUNCATED_BY_PLAYER_PIPELINE)
    expect(32,null,16,state=State.TRUNCATED_BY_PLAYER_PIPELINE)
    expect(32,32,null,decFloat=true,state=State.FLOAT32_QUANTIZES_INT32_MANTISSA)
    expect(32,99,32,state=State.UNOBSERVED)
    println("WAVE2_PRECISION_EVIDENCE=PASS checks=$count")
}
