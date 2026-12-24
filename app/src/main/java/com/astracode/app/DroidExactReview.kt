package com.astracode.app

/** Revision.diff() deliberately clips display at 12k; source-designer confirmation must never approve unseen changes. */
internal fun exactDroidReviewDiff(change:Revision):String{
    val old=change.before.orEmpty().lines()
    val new=change.after.orEmpty().lines()
    val first=(0 until minOf(old.size,new.size)).firstOrNull{old[it]!=new[it]}?:minOf(old.size,new.size)
    var last=0
    while(last+first<minOf(old.size,new.size)&&old[old.lastIndex-last]==new[new.lastIndex-last])last++
    val diff=change.path+" · line "+(first+1)+"\n"+
        (old.subList(first,old.size-last).map{"− "+it}+new.subList(first,new.size-last).map{"+ "+it}).joinToString("\n")
    require(diff.length<=12000){"Change exceeds exact review limit; make smaller edits in normal editor"}
    return diff
}
