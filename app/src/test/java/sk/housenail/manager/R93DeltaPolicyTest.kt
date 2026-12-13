package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R93DeltaPolicyTest {
    private val a="a".repeat(32)
    private val b="b".repeat(32)
    private val c="c".repeat(32)
    @Test fun reorderAndReplace(){
        val prior=R93DeltaPolicy.Snapshot(listOf(a,b),listOf("one","two"))
        val merged=R93DeltaPolicy.merge(1,false,listOf(b,c),listOf(R93DeltaPolicy.Upsert(c,"three")),prior){it}
        assertEquals(listOf("two","three"),merged?.rows)
        assertEquals(prior,R93DeltaPolicy.merge(1,true,null,null,prior){it})
    }
    @Test fun malformedWireFailsClosed(){
        val prior=R93DeltaPolicy.Snapshot(listOf(a),listOf("one"))
        assertNull(R93DeltaPolicy.merge(1,false,listOf(b),emptyList(),prior){it})
        assertNull(R93DeltaPolicy.merge(1,false,listOf(a,b),listOf(R93DeltaPolicy.Upsert(b,"one")),prior){it})
        assertNull(R93DeltaPolicy.merge(1,false,listOf(a),listOf(R93DeltaPolicy.Upsert(a,"new")),prior){it})
        assertNull(R93DeltaPolicy.merge(1,true,listOf(a),null,prior){it})
        assertNull(R93DeltaPolicy.merge<String>(1,true,null,null,null){it})
    }
}
