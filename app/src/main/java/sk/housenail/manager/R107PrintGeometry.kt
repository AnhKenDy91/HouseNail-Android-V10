package sk.housenail.manager

/** A4 trim and square QR placement from Manager iOS 21.10.153 HNPrintedCardsPDF. */
internal object R107PrintGeometry {
    private const val POINT=72.0/25.4
    data class Size(val widthMm:Double,val heightMm:Double){
        init{require(widthMm in 45.0..100.0&&heightMm in 30.0..70.0)}
    }
    data class Frame(val x:Double,val y:Double,val width:Double,val height:Double){
        val right get()=x+width
        val bottom get()=y+height
    }
    fun parse(width:String,height:String):Size?=runCatching{
        Size(width.trim().replace(',','.').toDouble(),height.trim().replace(',','.').toDouble())
    }.getOrNull()
    fun parseBleed(value:String):Double? = value.trim().replace(',','.').toDoubleOrNull()?.takeIf{it in 0.0..5.0}
    fun printerMedia(size:Size,bleed:Double):Frame{
        require(bleed in 0.0..5.0)
        return Frame(0.0,0.0,(size.widthMm+2*bleed)*POINT,(size.heightMm+2*bleed)*POINT)
    }
    fun printerTrim(size:Size,bleed:Double):Frame{
        require(bleed in 0.0..5.0)
        return Frame(bleed*POINT,bleed*POINT,size.widthMm*POINT,size.heightMm*POINT)
    }
    fun cardIndex(slot:Int,back:Boolean):Int{
        require(slot in 0..7)
        return if(back)slot xor 1 else slot
    }
    fun a4Frame(size:Size,slot:Int):Frame{
        require(slot in 0..7)
        val w=size.widthMm;val h=size.heightMm
        return Frame(((210.0-2*w-2)/2+(slot%2)*(w+2))*POINT,
            (8+(slot/2)*(h+2))*POINT,w*POINT,h*POINT)
    }
    fun qrFrame(trim:Frame):Frame{
        val side=minOf(trim.width*39.3/85,trim.height*39.3/55)
        return Frame(trim.x+trim.width*60.35/85-side/2,
            trim.y+trim.height*27.35/55-side/2,side,side)
    }
}
