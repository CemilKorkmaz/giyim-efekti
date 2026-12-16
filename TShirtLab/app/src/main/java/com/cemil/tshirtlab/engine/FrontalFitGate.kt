package com.cemil.tshirtlab.engine

import kotlin.math.max
import kotlin.math.min

/** Conservative short-sleeve frontal preview heuristic, not a pose or accuracy classifier.
 * Reads the observed alpha only; never manufactures missing garment pixels.
 */
object FrontalFitGate {
    data class Decision(val reasons: List<String>) {
        val allowed: Boolean get() = reasons.isEmpty()
    }

    fun assess(mask: ByteArray, width: Int, height: Int, garmentType: String = "tshirt"): Decision {
        require(width > 0 && height > 0 && width.toLong()*height == mask.size.toLong())
        fun on(i: Int) = (mask[i].toInt() and 255) > 127
        var x0=width; var y0=height; var x1=0; var y1=0; var count=0
        for (y in 0 until height) for (x in 0 until width) if (on(y*width+x)) {
            count++; x0=min(x0,x); y0=min(y0,y); x1=max(x1,x+1); y1=max(y1,y+1)
        }
        if (count==0) return Decision(listOf("empty-mask"))
        val w=x1-x0; val h=y1-y0
        val reasons=mutableListOf<String>()
        if (garmentType!="tshirt") reasons.add("unsupported-garment")
        val area=count.toDouble()/mask.size
        if (area<.015 || min(w,h)<32) reasons.add("tiny-mask")
        if (area>.85) reasons.add("almost-full-frame")
        if (w.toDouble()/h !in .45..2.2) reasons.add("unusual-aspect")
        fun at(x:Int,y:Int)=on((y+y0)*width+x+x0)
        fun fill(ya:Double,yb:Double,xa:Double,xb:Double):Double {
            val l=(w*xa).toInt(); val r=max(l+1,(w*xb).toInt())
            val t=(h*ya).toInt(); val b=max(t+1,(h*yb).toInt())
            var n=0
            for(y in t until b) for(x in l until r) if(at(x,y)) n++
            return n.toDouble()/((r-l)*(b-t))
        }
        if(fill(.35,.85,.30,.70)<.80 || fill(.70,.95,.30,.70)<.70) reasons.add("incomplete-torso")
        var intersection=0; var union=0
        for(y in 0 until h) for(x in 0 until w){
            val a=at(x,y); val b=at(w-1-x,y)
            if(a&&b) intersection++
            if(a||b) union++
        }
        if(intersection.toDouble()/max(1,union)<.50) reasons.add("strong-asymmetry")
        // Skip component allocation for masks already certain to be blocked only if all
        // reasons are not needed. Here report all reasons to match the desktop reference.
        val remaining=ByteArray(w*h)
        for(y in 0 until h) for(x in 0 until w) if(at(x,y)) remaining[y*w+x]=1
        val queue=IntArray(count)
        var largest=0
        for(i in remaining.indices) {
            if(remaining[i].toInt()==0) continue
            var head=0; var tail=1; queue[0]=i; remaining[i]=0
            while(head<tail){
                val cur=queue[head++]; val cy=cur/w; val cx=cur%w
                for(ny in max(0,cy-1)..min(h-1,cy+1)) for(nx in max(0,cx-1)..min(w-1,cx+1)){
                    val n=ny*w+nx
                    if(remaining[n].toInt()!=0){ remaining[n]=0; queue[tail++]=n }
                }
            }
            largest=max(largest,tail)
        }
        if(largest.toDouble()/count<.90) reasons.add("fragmented-mask")
        fun rowBounds(start:Double,end:Double):Pair<List<Int>,List<Int>>{
            val left=mutableListOf<Int>(); val right=mutableListOf<Int>()
            val first=(h*start).toInt()
            for(y in first until max(first+1,(h*end).toInt())){
                var l=w; var r=0
                for(x in 0 until w) if(at(x,y)){l=min(l,x);r=max(r,x+1)}
                if(r>l){left.add(l);right.add(r)}
            }
            return left to right
        }
        fun percentile(values:List<Int>,q:Double):Double{
            val v=values.sorted(); val position=(v.size-1)*q
            val lo=position.toInt();val hi=min(v.lastIndex,lo+1)
            return v[lo]+(v[hi]-v[lo])*(position-lo)
        }
        val (ul,ur)=rowBounds(.12,.48);val (tl,tr)=rowBounds(.52,.82)
        val left=if(ul.isNotEmpty()&&tl.isNotEmpty()) max(0.0,percentile(tl,.5)-percentile(ul,.2))/w else 0.0
        val right=if(ur.isNotEmpty()&&tr.isNotEmpty()) max(0.0,percentile(ur,.8)-percentile(tr,.5))/w else 0.0
        if(min(left,right)<.035) reasons.add("bilateral-sleeves-not-established")
        if(y1>=height-2) reasons.add("hem-outside-source")
        if(x0<=2||x1>=width-2||y0<=2) reasons.add("garment-touches-source-boundary")
        return Decision(reasons)
    }

    fun message(reason:String):String = when(reason){
        "empty-mask" -> "Kumaş bulunamadı."
        "unsupported-garment" -> "Giysi kısa kollu tişört olarak uygun değil."
        "tiny-mask" -> "Kumaş alanı çok küçük."
        "almost-full-frame" -> "Maske fotoğrafın neredeyse tamamını kaplıyor."
        "unusual-aspect" -> "Tişörtün en-boy oranı olağan dışı."
        "incomplete-torso" -> "Gövde veya etek bölgesi eksik görünüyor."
        "strong-asymmetry" -> "Tişört şekli çok asimetrik."
        "fragmented-mask" -> "Kumaş birbirinden kopuk parçalara ayrılmış."
        "bilateral-sleeves-not-established" -> "İki kolun da görünür olduğu doğrulanamadı."
        "hem-outside-source" -> "Tişörtün alt kenarı kadraj dışında olabilir."
        "garment-touches-source-boundary" -> "Tişört fotoğraf sınırına değiyor."
        else -> reason
    }
}
