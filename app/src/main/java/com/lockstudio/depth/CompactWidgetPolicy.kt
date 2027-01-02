package com.lockstudio.depth

// [BARU] A deterministic packing policy; never discard an enabled slot.
internal object CompactWidgetPolicy {
    fun <T> pack(ids:List<T>,columns:Int,weight:(T)->Int):List<List<T>> {
        val cols=columns.coerceAtLeast(1)
        val rows=mutableListOf<List<T>>()
        val current=mutableListOf<T>()
        var used=0
        for(id in ids){
            val span=weight(id).coerceIn(1,cols)
            if(used+span>cols){rows.add(current.toList());current.clear();used=0}
            current.add(id);used+=span
        }
        if(current.isNotEmpty())rows.add(current.toList())
        return rows
    }
    // [BARU] Allow a pair of capsules to share a narrow row; renderer scales spans proportionately.
    fun <T> adaptivePack(ids:List<T>,columns:Int,weight:(T)->Int):List<List<T>> {
        val cols=columns.coerceAtLeast(1)
        val rows=mutableListOf<List<T>>()
        val current=mutableListOf<T>()
        var used=0
        for(id in ids){
            val span=weight(id).coerceIn(1,cols)
            val fits=used+span<=cols
            val compress=cols>=2 && current.size<cols &&
                (current.size==1 || (current.size==2&&used+span<=cols+1))
            if(current.isNotEmpty()&&!fits&&!compress){rows.add(current.toList());current.clear();used=0}
            current.add(id);used+=span
        }
        if(current.isNotEmpty())rows.add(current.toList())
        return rows
    }
    const val MAX_WIDGETS=4 // [BARU] All enabled cards fit at most two rows.
    fun cap(ids:List<String>):List<String>{
        val distinct=ids.distinct()
        val first=distinct.take(MAX_WIDGETS)
        // Preserve the owner's previously enabled event calendar during migration.
        if("calendar" in distinct&&"calendar" !in first)return first.dropLast(1)+"calendar"
        return first
    }
    fun change(ids:List<String>,id:String,on:Boolean):List<String>{
        val current=cap(ids)
        return if(on){if(id in current||current.size>=MAX_WIDGETS)current else current+id}
        else current.filterNot{it==id}
    }
    fun visibleRows(ids:List<String>,columns:Int,weight:(String)->Int):List<List<String>>{
        val selected=cap(ids)
        if(selected.isEmpty())return emptyList()
        if(selected.size<=columns&&selected.sumOf(weight)<=columns)return listOf(selected)
        return selected.chunked(2)
    }
    // [BARU] A vertical capsule takes one column over both rows; the other cards share the remaining columns.
    const val TALL_ROWS=2
    fun rowsBesideTall(others:List<String>,columns:Int,weight:(String)->Int)=
        visibleRows(others,(columns-1).coerceAtLeast(1),weight)
    // [BARU] A vertical capsule needs the room of two rows even on its own.
    fun spaceCount(count:Int,tall:Boolean)=if(tall)maxOf(count,3) else count
    /** [drawn]: the drawn widgets have higher rows than the classic ones. */
    fun rowBudgetDp(count:Int,drawn:Boolean=false)=if(count<3)84f else if(drawn)168f else 136f
}
