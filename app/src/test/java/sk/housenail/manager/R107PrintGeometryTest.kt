package sk.housenail.manager

import org.junit.Assert.*
import org.junit.Test

class R107PrintGeometryTest {
    private val p=R107PrintGeometry
    @Test fun validatesSameA4SizesAsIpa(){
        assertEquals(p.parse("85.6","54"),p.parse("85,6","54"))
        assertNotNull(p.parse("45","30"));assertNotNull(p.parse("100","70"))
        assertNull(p.parse("44.99","55"));assertNull(p.parse("85","70.1"))
        assertNull(p.parse("NaN","55"));assertNull(p.parse("85","Infinity"))
        assertNull(p.parse("","55"))
    }
    @Test fun a4FramesAndQrRemainInsidePageAndTrim(){
        for(w in listOf(45.0,85.0,85.6,90.0,100.0))for(h in listOf(30.0,54.0,55.0,70.0)){
            for(slot in 0..7){
                val f=p.a4Frame(R107PrintGeometry.Size(w,h),slot)
                val qr=p.qrFrame(f)
                assertTrue(f.x>=0&&f.y>=0&&f.right<=595.0&&f.bottom<=842.0)
                assertTrue(qr.x>=f.x&&qr.y>=f.y&&qr.right<=f.right&&qr.bottom<=f.bottom)
                assertEquals(qr.width,qr.height,0.000001)
            }
        }
    }
    @Test fun backsMirrorSlotsWithoutChangingCardIdentity(){
        assertEquals((0..7).toList(),(0..7).map{p.cardIndex(it,false)})
        assertEquals(listOf(1,0,3,2,5,4,7,6),(0..7).map{p.cardIndex(it,true)})
        assertEquals(listOf(0,1,2),(0..7).map{p.cardIndex(it,true)}.filter{it<3}.sorted())
        for(slot in 0..7)assertEquals(slot,p.cardIndex(p.cardIndex(slot,true),true))
    }
}
