package sk.housenail.manager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.LayerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** QA implementation of the iOS R107 press contract, without server mutations. */
internal object R107ProfessionalPrint {
    private const val LIMIT = 24L*1024*1024
    private const val INVALID = "Chọn PDF tối đa 24 MB, đúng 2 trang ngang, không khóa và không xoay trang."
    private val codePattern=Regex("HNP[A-F0-9]{32}")
    data class Settings(val size:R107PrintGeometry.Size,val bleed:Double,val template:File?){
        init{require(bleed in 0.0..5.0)}
    }
    data class Preview(val candidate:File?,val name:String,val front:Bitmap,val back:Bitmap,
                       val fullFront:Bitmap?,val fullBack:Bitmap?)
    private fun storage(c:Context)=File(c.filesDir,"print-template").apply{check(isDirectory||mkdirs())}
    fun template(c:Context)=File(storage(c),"HouseNail-Print-Template.pdf")
    private fun scratch(c:Context)=MemoryUsageSetting.setupTempFileOnly(256L*1024*1024).setTempDir(c.cacheDir)
    private fun initialize(c:Context)=PDFBoxResourceLoader.init(c.applicationContext)
    private fun validBox(b:PDRectangle)=listOf(b.lowerLeftX,b.lowerLeftY,b.upperRightX,b.upperRightY,b.width,b.height)
        .all{it.isFinite()}&&b.width>0&&b.height>0&&b.width<=14400&&b.height<=14400
    private fun openTemplate(c:Context,f:File):PDDocument{
        require(f.isFile&&f.length() in 1..LIMIT){INVALID}
        initialize(c)
        val d=PDDocument.load(f,scratch(c))
        try{
            require(!d.isEncrypted&&d.numberOfPages==2){INVALID}
            for(i in 0..1){
                val p=d.getPage(i);val trim=p.trimBox
                require(p.rotation==0&&validBox(p.mediaBox)&&validBox(trim)&&trim.width>trim.height){INVALID}
            }
            return d
        }catch(e:Exception){d.close();throw e}
    }
    fun stage(c:Context,uri:Uri):File{
        val f=File.createTempFile("candidate-",".pdf",storage(c))
        try{
            c.contentResolver.openInputStream(uri)?.use{input->
                f.outputStream().use{output->
                    val buffer=ByteArray(32768);var count=0L
                    while(true){
                        val n=input.read(buffer);if(n<0)break
                        count+=n;require(count<=LIMIT){INVALID};output.write(buffer,0,n)
                    }
                    require(count>0){INVALID}
                }
            }?:error(INVALID)
            openTemplate(c,f).use{}
            return f
        }catch(e:Exception){f.delete();throw e}
    }
    fun save(c:Context,f:File){
        require(f.parentFile?.canonicalFile==storage(c).canonicalFile&&f.name.startsWith("candidate-"))
        openTemplate(c,f).use{}
        Files.move(f.toPath(),template(c).toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
    }
    private fun validate(id:String,codes:List<String>){
        require(runCatching{UUID.fromString(id).toString().equals(id,true)}.getOrDefault(false)&&
            codes.size in 1..2000&&codes.toSet().size==codes.size&&codes.all(codePattern::matches)){"Lô QR không hợp lệ."}
    }
    private data class Art(val image:PDImageXObject?=null,val form:PDFormXObject?=null,val source:PDRectangle?=null)
    private fun artwork(c:Context,d:PDDocument,t:File?,sides:List<Boolean>):Map<Boolean,Art>{
        if(t==null)return sides.distinct().associateWith{back->
            val name=if(back)"hn-loyalty-print-back.jpg" else "hn-loyalty-print-front.jpg"
            Art(image=PDImageXObject.createFromByteArray(d,c.assets.open(name).use{it.readBytes()},name))
        }
        return openTemplate(c,t).use{source->
            val utility=LayerUtility(d)
            sides.distinct().associateWith{back->
                val index=if(back)1 else 0
                val p=source.getPage(index);val trim=p.trimBox
                p.cropBox=p.mediaBox
                val form=utility.importPageAsForm(source,index)
                // Use original PDF user-space, including bleed outside trim.
                form.cosObject.removeItem(COSName.MATRIX)
                form.setBBox(p.mediaBox)
                Art(form=form,source=trim)
            }
        }
    }
    private fun rect(f:R107PrintGeometry.Frame,height:Double)=PDRectangle(
        f.x.toFloat(),(height-f.bottom).toFloat(),f.width.toFloat(),f.height.toFloat())
    private fun path(s:PDPageContentStream,f:R107PrintGeometry.Frame,height:Double){
        s.addRect(f.x.toFloat(),(height-f.bottom).toFloat(),f.width.toFloat(),f.height.toFloat())
    }
    private fun draw(s:PDPageContentStream,a:Art,f:R107PrintGeometry.Frame,height:Double,back:Boolean,
                     payload:String?,trimOnly:Boolean){
        s.saveGraphicsState()
        try{
            if(trimOnly){path(s,f,height);s.clip()}
            s.saveGraphicsState()
            try{
                val x=f.x.toFloat();val y=(height-f.bottom).toFloat()
                val w=f.width.toFloat();val h=f.height.toFloat()
                val image=a.image
                if(image!=null){
                    val bx=w*3f/85f;val by=h*3f/55f
                    s.drawImage(image,x-bx,y-by,w+2*bx,h+2*by)
                    if(back){
                        s.setNonStrokingColor(1f,1f,1f)
                        s.addRect(x+w*40.7f/85f,y+h*(1f-47f/55f),w*39.3f/85f,h*39.3f/55f);s.fill()
                    }
                }else{
                    val source=checkNotNull(a.source);val sx=w/source.width;val sy=h/source.height
                    s.transform(Matrix(sx,0f,0f,sy,x-source.lowerLeftX*sx,y-source.lowerLeftY*sy))
                    s.drawForm(checkNotNull(a.form))
                }
            }finally{s.restoreGraphicsState()}
            if(payload!=null){
                val q=R107PrintGeometry.qrFrame(f)
                val matrix=Encoder.encode(payload,ErrorCorrectionLevel.M).matrix
                val module=(q.width/(matrix.width+8)).toFloat()
                val x=q.x.toFloat();val y=(height-q.bottom).toFloat()
                s.setNonStrokingColor(1f,1f,1f);path(s,q,height);s.fill()
                s.setNonStrokingColor(0f,0f,0f)
                for(row in 0 until matrix.height){
                    var col=0
                    while(col<matrix.width){
                        if(matrix.get(col,row).toInt()!=1){col++;continue}
                        val start=col
                        while(col<matrix.width&&matrix.get(col,row).toInt()==1)col++
                        s.addRect(x+(start+4)*module,y+(matrix.height+3-row)*module,(col-start)*module,module)
                    }
                }
                s.fill()
            }
        }finally{s.restoreGraphicsState()}
    }
    private fun page(d:PDDocument,media:R107PrintGeometry.Frame,trim:R107PrintGeometry.Frame?,showBleed:Boolean):PDPage{
        val p=PDPage(rect(media,media.height))
        if(trim!=null){
            p.trimBox=rect(trim,media.height);p.bleedBox=rect(media,media.height)
            p.cropBox=rect(if(showBleed)media else trim,media.height)
        }
        d.addPage(p);return p
    }
    private fun url(code:String)="https://housenail.sk/loyalty.html?card=$code"
    fun a4(c:Context,id:String,codes:List<String>,settings:Settings):File{
        validate(id,codes);initialize(c)
        val folder=File(c.cacheDir,"printed").apply{check(isDirectory||mkdirs())}
        val target=File(folder,"HouseNail-QR-"+id+".pdf")
        val temp=File.createTempFile("a4-",".tmp",folder)
        try{
            PDDocument(scratch(c)).use{d->
                val art=artwork(c,d,settings.template,listOf(false,true))
                val media=R107PrintGeometry.Frame(0.0,0.0,210*72.0/25.4,297*72.0/25.4)
                for(cards in codes.chunked(8))for(back in listOf(false,true)){
                    PDPageContentStream(d,page(d,media,null,true)).use{s->
                        for(slot in 0..7){
                            val code=cards.getOrNull(R107PrintGeometry.cardIndex(slot,back))?:continue
                            draw(s,art.getValue(back),R107PrintGeometry.a4Frame(settings.size,slot),media.height,
                                back,if(back)url(code)else null,true)
                        }
                    }
                }
                d.save(temp)
            }
            Files.move(temp.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING);return target
        }finally{temp.delete()}
    }
    fun press(c:Context,id:String,codes:List<String>,settings:Settings):List<File>{
        validate(id,codes);initialize(c)
        val folder=File(c.cacheDir,"printed/"+id+"/"+UUID.randomUUID()).apply{check(mkdirs())}
        val front=File(folder,"HouseNail-"+id+"-Mat-truoc-1-trang.pdf")
        val rear=File(folder,"HouseNail-"+id+"-Mat-sau-"+codes.size+"-QR.pdf")
        val media=R107PrintGeometry.printerMedia(settings.size,settings.bleed)
        val trim=R107PrintGeometry.printerTrim(settings.size,settings.bleed)
        try{
            for(back in listOf(false,true)){
                PDDocument(scratch(c)).use{d->
                    val art=artwork(c,d,settings.template,listOf(back)).getValue(back)
                    val contents:List<String?> = if(back)codes.map(::url) else listOf(null)
                    for(value in contents){
                        PDPageContentStream(d,page(d,media,trim,false)).use{draw(it,art,trim,media.height,back,value,false)}
                    }
                    d.save(if(back)rear else front)
                }
            }
            check(front.length()>0&&rear.length()>0);return listOf(front,rear)
        }catch(e:Exception){folder.deleteRecursively();throw e}
    }
    fun preview(c:Context,name:String,candidate:File?,settings:Settings):Preview{
        initialize(c)
        val temp=File.createTempFile("print-preview-",".pdf",c.cacheDir)
        try{
            PDDocument(scratch(c)).use{d->
                val art=artwork(c,d,settings.template,listOf(false,true))
                val variants=if(settings.bleed>0)listOf(0.0,settings.bleed)else listOf(0.0)
                for(b in variants){
                    val media=R107PrintGeometry.printerMedia(settings.size,b)
                    val trim=R107PrintGeometry.printerTrim(settings.size,b)
                    for(back in listOf(false,true)){
                        PDPageContentStream(d,page(d,media,trim,true)).use{
                            draw(it,art.getValue(back),trim,media.height,back,if(back)"HOUSE NAIL - UKAZKA QR" else null,false)
                        }
                    }
                }
                d.save(temp)
            }
            val fd=ParcelFileDescriptor.open(temp,ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer=try{PdfRenderer(fd)}catch(e:Exception){fd.close();throw e}
            renderer.use{pdf->
                fun image(index:Int):Bitmap=pdf.openPage(index).use{p->
                    val width=900
                    val height=(width.toDouble()*p.height/p.width).toInt().coerceIn(1,1800)
                    val bitmap=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.WHITE)
                    p.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    if(index>=2){
                        val bx=(width*settings.bleed/(settings.size.widthMm+2*settings.bleed)).toFloat()
                        val by=(height*settings.bleed/(settings.size.heightMm+2*settings.bleed)).toFloat()
                        Canvas(bitmap).drawRect(bx,by,width-bx,height-by,Paint(Paint.ANTI_ALIAS_FLAG).apply{
                            color=Color.BLUE;style=Paint.Style.STROKE;strokeWidth=2f
                            pathEffect=DashPathEffect(floatArrayOf(8f,6f),0f)
                        })
                    }
                    bitmap
                }
                return Preview(candidate,name,image(0),image(1),
                    if(pdf.pageCount==4)image(2)else null,if(pdf.pageCount==4)image(3)else null)
            }
        }finally{temp.delete()}
    }
}
