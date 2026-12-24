package com.astracode.app

/** Portable conservative regex subset for imported TextMate data. Android's
 * regex engine is native and may bypass CharSequence access accounting. Bound
 * backtracking structure before compile, then charge search work on every
 * attempted match. This deliberately declines ambiguous patterns. */
internal data class TextMateRegexCost(
    val minimumWidth:Int,val units:Int,val choices:Int,val repeated:Boolean,val backtracking:Boolean,
    val lineFeedLocal:Boolean=false
){
    fun searchWork(regionLength:Int,sourceLength:Int):Long{
        val n=regionLength.toLong()+1L
        if(backtracking&&repeated&&regionLength>2048)return Long.MAX_VALUE
        val linear=n*units.coerceAtLeast(1)*choices+sourceLength.toLong()
        return if(backtracking&&repeated)linear*n else linear
    }
    /**
     * A proven LF-local pattern cannot consume any text beyond the next LF.
     * Bound its backtracking search by the sum of per-line quadratic costs
     * (including one extra boundary position), without changing the actual
     * matcher region or its anchor/word-boundary/CRLF semantics. The native
     * engine is initialized once per locate(), so charge several full-source
     * conversion/setup passes plus the linear accounting needed to inspect lines.
     * All unproven patterns keep the original full-region work estimate.
     */
    fun searchWork(text:String,from:Int,to:Int):Long{
        val regionLength=to-from
        if(!lineFeedLocal||!backtracking||!repeated||text.length<=2048)
            return searchWork(regionLength,text.length)
        var work=3L*text.length+regionLength.toLong()
        val factor=units.coerceAtLeast(1).toLong()*choices
        var length=0
        fun finishLine():Boolean{
            if(length>2048)return false
            val n=length.toLong()+2L
            work+=n*n*factor
            length=0
            return true
        }
        for(i in from until to){
            if(text[i]=='\n'){
                if(!finishLine())return Long.MAX_VALUE
            }else{
                if(++length>2048)return Long.MAX_VALUE
            }
        }
        if(!finishLine())return Long.MAX_VALUE
        return work
    }

}
internal fun analyzeTextMateRegex(expression:String):TextMateRegexCost=TextMateRegexParser(expression).analyze()

private data class RegexDomain(val ascii:Set<Char>,val nonAscii:Boolean){
    fun union(other:RegexDomain)=RegexDomain(ascii+other.ascii,nonAscii||other.nonAscii)
    fun disjoint(other:RegexDomain)=!(nonAscii&&other.nonAscii)&&ascii.none{it in other.ascii}
}
private val regexAscii=(0..127).map{it.toChar()}.toSet()
private val regexEmpty=RegexDomain(emptySet(),false)
private val regexUnknown=RegexDomain(regexAscii,true)
private fun regexLiteral(ch:Char)=if(ch.code<128)RegexDomain(setOf(ch),false)else RegexDomain(emptySet(),true)
private fun mergeDomain(a:RegexDomain?,b:RegexDomain?):RegexDomain?=when{a==null->b;b==null->a;else->a.union(b)}
private data class RegexShape(
    val minimum:Int=0,val units:Int=1,val choices:Int=1,val domain:RegexDomain=regexEmpty,
    val repeats:RegexDomain?=null,val leadingFixed:RegexDomain?=null,val trailingFixed:RegexDomain?=null,
    val backtracking:Boolean=false,val compound:Boolean=false,
    val mayConsumeLf:Boolean= '\n' in domain.ascii
)
private data class RegexClassAtom(val domain:RegexDomain,val literal:Char?=null,
    val knownAscii:Set<Char> = domain.ascii)
private class TextMateRegexParser(private val raw:String){
    private var at=0
    private var nesting=0
    private var hasWordBoundary=false
    private fun invalid():Nothing=throw IllegalArgumentException("Unsupported or potentially expensive TextMate regex")
    private fun requireSafe(ok:Boolean){if(!ok)invalid()}
    private fun peek()=raw.getOrNull(at)
    private fun take(c:Char):Boolean=if(peek()==c){at++;true}else false
    private fun boundedUnits(n:Long):Int{requireSafe(n in 1L..4096L);return n.toInt()}
    private fun boundedChoices(n:Long):Int{requireSafe(n in 1L..64L);return n.toInt()}
    fun analyze():TextMateRegexCost{
        requireSafe(raw.length in 1..180)
        val shape=alternation()
        requireSafe(at==raw.length)
        return TextMateRegexCost(shape.minimum,shape.units,shape.choices,shape.repeats!=null,shape.backtracking,
            !shape.mayConsumeLf&&(!hasWordBoundary||!shape.domain.nonAscii))
    }
    private fun alternation():RegexShape{
        val branches=mutableListOf(sequence())
        while(take('|'))branches+=sequence()
        if(branches.size==1)return branches.single()
        requireSafe(branches.size<=32)
        fun combinedBoundary(values:List<RegexDomain?>):RegexDomain?=
            if(values.any{it==null})null else values.filterNotNull().fold(regexEmpty){a,b->a.union(b)}
        return RegexShape(
            minimum=branches.minOf{it.minimum},
            units=boundedUnits(branches.sumOf{it.units.toLong()}),
            choices=boundedChoices(branches.sumOf{it.choices.toLong()}),
            domain=branches.map{it.domain}.fold(regexEmpty){a,b->a.union(b)},
            repeats=branches.fold<RegexShape,RegexDomain?>(null){a,b->mergeDomain(a,b.repeats)},
            leadingFixed=combinedBoundary(branches.map{it.leadingFixed}),
            trailingFixed=combinedBoundary(branches.map{it.trailingFixed}),
            backtracking=branches.any{it.backtracking},
            mayConsumeLf=branches.any{it.mayConsumeLf}
        )
    }
    private fun sequence():RegexShape{
        val nodes=mutableListOf<RegexShape>()
        while(at<raw.length&&peek()!=')'&&peek()!='|')nodes+=quantified(atom())
        if(nodes.isEmpty())return RegexShape() // empty branch is allowed only where the outer rule may be zero-width (an end)
        var pending:RegexDomain?=null
        var repeatDomain:RegexDomain?=null
        var choices=1
        var minimum=0
        var units=0
        var backtracking=false
        for(node in nodes){
            if(repeatDomain!=null)backtracking=true // a later token can cause retry of an earlier variable-length match
            backtracking=backtracking||node.backtracking
            choices=boundedChoices(choices.toLong()*node.choices)
            units=boundedUnits(units.toLong()+node.units)
            minimum+=node.minimum
            requireSafe(minimum<=4096)
            val next=node.repeats
            val earlier=pending
            if(next!=null){
                // Adjacent overlapping repetitions, including optional groups, can
                // have exponentially many splits. A provably disjoint domain or
                // mandatory separating token is required before another repeat.
                val separated=earlier!=null&&node.leadingFixed?.let{earlier.disjoint(it)}==true
                requireSafe(earlier==null||earlier.disjoint(next)||separated)
                pending=if(separated&&node.minimum>0)next else mergeDomain(earlier,next)
                val after=pending
                if(node.minimum>0&&after!=null&&node.trailingFixed?.let{after.disjoint(it)}==true)pending=null
                repeatDomain=mergeDomain(repeatDomain,next)
            }else if(earlier!=null&&node.minimum>0&&node.domain.disjoint(earlier)){
                pending=null
            }
        }
        fun edge(items:List<RegexShape>,leading:Boolean):RegexDomain?{
            for(node in items){
                val fixed=if(leading)node.leadingFixed else node.trailingFixed
                // An optional leading token can disappear, so it cannot
                // prove a mandatory separator before a later repeated atom.
                if(node.repeats!=null)return fixed.takeIf{node.minimum>0}
                if(node.minimum>0)return fixed
            }
            return null
        }
        return RegexShape(minimum,units,choices,nodes.fold(regexEmpty){a,b->a.union(b.domain)},repeatDomain,
            edge(nodes,true),edge(nodes.asReversed(),false),backtracking,mayConsumeLf=nodes.any{it.mayConsumeLf})
    }
    private fun fixed(domain:RegexDomain,mayConsumeLf:Boolean='\n' in domain.ascii)=RegexShape(minimum=1,domain=domain,
        leadingFixed=domain,trailingFixed=domain,mayConsumeLf=mayConsumeLf)
    private fun atom():RegexShape{
        val ch=peek()?:invalid()
        at++
        return when(ch){
            '('->{
                requireSafe(++nesting<=8)
                if(take('?'))requireSafe(take(':'))
                val inner=alternation()
                requireSafe(take(')'))
                nesting--
                inner.copy(compound=true)
            }
            '['->fixed(characterClass())
            '\\'->{
                val escaped=escaped(false)
                if(escaped==null)RegexShape() else fixed(escaped.domain)
            }
            '^','$'->RegexShape()
            '.'->fixed(regexUnknown,mayConsumeLf=false)
            '*','+','?','{','}',']'->invalid()
            else->fixed(regexLiteral(ch))
        }
    }
    private fun quantified(atom:RegexShape):RegexShape{
        val min:Int
        val max:Int?
        when(peek()){
            '*'->{at++;min=0;max=null}
            '+'->{at++;min=1;max=null}
            '?'->{at++;min=0;max=1}
            '{'->{
                at++
                min=repeatNumber()
                max=if(take(',')){if(peek()=='}')null else repeatNumber()}else min
                requireSafe(take('}')&&(max==null||max>=min))
            }
            else->return atom
        }
        // A single lazy/possessive suffix does not create an independent repeat.
        if(peek()=='?'||peek()=='+')at++
        requireSafe(atom.minimum>0&&max!=0)
        if(min==1&&max==1)return atom
        if(min==0&&max==1){
            // An optional group may contain a repeat only behind a fixed
            // separator (e.g. (= [0-9]+)?). Nullable nested options and
            // unseparated nested quantifiers are not supported.
            requireSafe(atom.repeats==null||atom.leadingFixed!=null)
            return RegexShape(0,atom.units,boundedChoices(atom.choices.toLong()+1L),atom.domain,
                atom.domain,atom.leadingFixed,null,atom.backtracking,mayConsumeLf=atom.mayConsumeLf)
        }
        // Repeating ambiguous alternatives or a variable-width inner repeat
        // is not safe in a backtracking engine, even with a finite outer count.
        requireSafe(atom.repeats==null&&atom.choices==1)
        // Unbounded native group loops can also grow engine recursion state;
        // leave unbounded repetition to single character atoms only.
        requireSafe(max!=null||!atom.compound)
        val units=boundedUnits(atom.units.toLong()*(max?:min.coerceAtLeast(1)))
        val width=atom.minimum.toLong()*min
        requireSafe(width<=4096)
        return if(max==min)RegexShape(width.toInt(),units,1,atom.domain,null,atom.leadingFixed,atom.trailingFixed,atom.backtracking,mayConsumeLf=atom.mayConsumeLf)
        else RegexShape(width.toInt(),units,1,atom.domain,atom.domain,null,null,atom.backtracking,mayConsumeLf=atom.mayConsumeLf)
    }
    private fun repeatNumber():Int{
        val start=at
        while(peek()?.let{it in '0'..'9'}==true)at++
        requireSafe(at-start in 1..2)
        val value=raw.substring(start,at).toIntOrNull()?:invalid()
        requireSafe(value<=64)
        return value
    }
    private fun characterClass():RegexDomain{
        val negate=take('^')
        var parts=0
        var domain=regexEmpty
        val knownAscii=mutableSetOf<Char>()
        while(peek()!=']'){
            requireSafe(at<raw.length)
            val start=classAtom()
            val range=peek()=='-'&&raw.getOrNull(at+1)!=']'
            val piece=if(range){
                at++
                val end=classAtom()
                val a=start.literal?:invalid();val b=end.literal?:invalid()
                requireSafe(a<=b)
                // The ASCII intersection of a literal range is exact, even
                // with a non-ASCII endpoint; unknown Unicode predicates are not.
                val ascii=(a.code..minOf(b.code,127)).map{it.toChar()}.toSet()
                knownAscii+=ascii
                RegexDomain(ascii,b.code>=128)
            }else{
                knownAscii+=start.knownAscii
                start.domain
            }
            parts++
            domain=domain.union(piece)
        }
        requireSafe(parts>0&&take(']'))
        // Complement only definitely matched ASCII members. Complementing an
        // overapproximation (e.g. unknown \p) would incorrectly prove that
        // negated Unicode classes cannot match LF or another ASCII repeat.
        return if(negate)RegexDomain(regexAscii-knownAscii,true)else domain
    }
    private fun classAtom():RegexClassAtom{
        val ch=peek()?:invalid()
        at++
        requireSafe(ch!='['&&ch!=']'&&!(ch=='&'&&peek()=='&'))
        return if(ch=='\\')escaped(true)?:invalid() else RegexClassAtom(regexLiteral(ch),ch)
    }
    private fun escaped(inClass:Boolean):RegexClassAtom?{
        val ch=peek()?:invalid()
        at++
        fun literal(value:Char)=RegexClassAtom(regexLiteral(value),value)
        val digits=('0'..'9').toSet()
        val word=digits+('a'..'z').toSet()+('A'..'Z').toSet()+'_'
        val space=setOf(' ','\t','\r','\n','\u000b','\u000c')
        fun category(values:Set<Char>,negated:Boolean)=RegexClassAtom(RegexDomain(if(negated)regexAscii-values else values,true))
        return when(ch){
            'd','D'->category(digits,ch=='D')
            'w','W'->category(word,ch=='W')
            's','S'->category(space,ch=='S')
            'h','H'->category(setOf(' ','\t'),ch=='H')
            'v','V'->category(setOf('\r','\n','\u000b','\u000c'),ch=='V')
            'n'->literal('\n')
            'r'->literal('\r')
            't'->literal('\t')
            'f'->literal('\u000c')
            'a'->literal('\u0007')
            'e'->literal('\u001b')
            'b'->if(inClass)literal('\b')else {hasWordBoundary=true;null}
            'B'->{requireSafe(!inClass);hasWordBoundary=true;null}
            'A','G','Z','z'->{requireSafe(!inClass);null}
            'u'->literal(hex(4).toChar())
            'x'->{
                if(take('{')){
                    val start=at
                    while(peek()?.let{it in '0'..'9'||it in 'a'..'f'||it in 'A'..'F'}==true)at++
                    requireSafe(at-start in 1..6)
                    val value=raw.substring(start,at).toIntOrNull(16)?:invalid()
                    requireSafe(take('}')&&value<=0x10ffff)
                    if(value<=0xffff)literal(value.toChar())else RegexClassAtom(RegexDomain(emptySet(),true))
                }else literal(hex(2).toChar())
            }
            'p','P'->{
                requireSafe(take('{'))
                val start=at
                while(peek()?.let{it.isLetterOrDigit()||it in "_-="}==true)at++
                requireSafe(at-start in 1..64&&take('}'))
                RegexClassAtom(regexUnknown,knownAscii=emptySet())
            }
            // Escaped punctuation is a literal; unsupported alphabetic/digit
            // escapes (backreferences, quoting, grapheme constructs) are refused.
            else->if(!ch.isLetterOrDigit())literal(ch)else invalid()
        }
    }
    private fun hex(count:Int):Int{
        requireSafe(at+count<=raw.length)
        val part=raw.substring(at,at+count)
        requireSafe(part.all{it in '0'..'9'||it in 'a'..'f'||it in 'A'..'F'})
        at+=count
        return part.toIntOrNull(16)?:invalid()
    }
}
