package com.lockstudio.depth

// [BARU] Render only explicit navigation instructions supplied by an ongoing, authorized notification.
internal object NavigationNowPolicy {
    data class Guidance(val instruction:String,val detail:String,val arrow:String)
    private val distance=Regex("""(?i)^\s*(\d+(?:[.,]\d+)?)\s*(km|m|mi|ft|kilometer(?:s)?|meter(?:s)?|mile(?:s)?|metre(?:s)?|kilometre(?:s)?|batu|kaki)\b""")
    private val left=Regex("""(?i)\b(?:turn|keep|bear|slight|sharp)\s+left\b|\bbelok\s+(?:ke\s+)?kiri\b|\bkekal\s+(?:di\s+)?kiri\b""")
    private val right=Regex("""(?i)\b(?:turn|keep|bear|slight|sharp)\s+right\b|\bbelok\s+(?:ke\s+)?kanan\b|\bkekal\s+(?:di\s+)?kanan\b""")
    private val straight=Regex("""(?i)\b(?:continue|go|head)\s+straight\b|\bterus\s+lurus\b""")
    private val uturn=Regex("""(?i)\b(?:make\s+a\s+)?u[- ]turn\b|\bpusingan\s+u\b""")
    private val other=Regex("""(?i)\b(?:roundabout|take\s+the\s+exit|take\s+exit|merge|exit|bulatan|susur\s+keluar)\b""")
    private fun clean(value:String)=value.replace(Regex("""\s+""")," ").trim().take(180)
    private fun explicit(value:String)=left.containsMatchIn(value)||right.containsMatchIn(value)||straight.containsMatchIn(value)||uturn.containsMatchIn(value)||other.containsMatchIn(value)
    fun isNavigation(packageName:String,category:String,title:String,body:String):Boolean =
        category=="navigation" || (packageName=="com.google.android.apps.maps" && (explicit(title)||explicit(body)) && (distance.containsMatchIn(title)||distance.containsMatchIn(body)||explicit(title)&&explicit(body)))
    fun guidance(title:String,body:String):Guidance? {
        val t=clean(title);val b=clean(body)
        if(t.isEmpty()&&b.isEmpty())return null
        val instruction=when{
            explicit(t)->t
            explicit(b)->b
            distance.containsMatchIn(t)&&b.isNotEmpty()->b
            t.isNotEmpty()->t
            else->b
        }
        val d=distance.find(instruction)?.value?.trim()
            ?:distance.find(t)?.value?.trim()?.takeIf{t.length<=it.length+3}
            ?:distance.find(b)?.value?.trim()?.takeIf{b.length<=it.length+3}
        val detail=d?:if(instruction==t)b.takeIf{it!=t}.orEmpty() else t.takeIf{it!=b}.orEmpty()
        val arrows=listOf(left to "←",right to "→",straight to "↑",uturn to "↶").filter{it.first.containsMatchIn(instruction)}
        // Do not pick a direction if one line contains conflicting or ambiguous maneuvers.
        val arrow=if(arrows.size==1&&!other.containsMatchIn(instruction))arrows.first().second else "•"
        return Guidance(instruction,detail,arrow)
    }
}
