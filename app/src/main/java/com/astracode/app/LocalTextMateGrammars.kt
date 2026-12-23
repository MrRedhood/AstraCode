package com.astracode.app

import android.content.Context
import androidx.compose.ui.text.SpanStyle
import org.json.JSONArray
import java.util.Locale
import java.util.regex.Pattern

/**
 * Bounded data-only TextMate JSON grammar subset (Java regex dialect).
 * Supports local repository includes, ordered match and begin/end rules with
 * nested patterns. Unsupported Oniguruma constructs/captures are refused.
 */
internal object LocalTextMateGrammars {
    const val GRAMMAR_LIMIT=32768
    private const val PREF="astracode_textmate_v1"
    private const val MAX_RULES=96
    private const val MAX_SPANS=2500
    private const val ACCESS_LIMIT=350000
    data class Rule(val scope:String,val begin:Pattern,val end:Pattern?=null,val children:List<Rule> = emptyList())
    data class Grammar(val scope:String,val name:String,val extensions:List<String>,val rules:List<Rule>,val raw:String)
    @Volatile private var state:List<Grammar> = emptyList()
    private val scopeName=Regex("[A-Za-z0-9_.-]{1,96}")
    private val extension=Regex("[A-Za-z0-9_+-]{1,24}(?:[.][A-Za-z0-9_+-]{1,24}){0,2}")
    private fun pattern(value:Any?,isEnd:Boolean):Pattern {
        val text=value as? String?:error("Expected a pattern string")
        require(text.length in 1..180){"Pattern length must be 1–180 characters"}
        // No lookarounds, conditionals, inline mode changes, recursion or backreferences.
        require(!Regex("\\\\(?:[1-9]|k|g)").containsMatchIn(text) &&
            !Regex("\\(\\?(?!:)").containsMatchIn(text)){"Unsupported regex construct"}
        val compiled=Pattern.compile(text,Pattern.MULTILINE)
        if(!isEnd)require(!compiled.matcher("").find()){"A match or begin pattern must consume text"}
        return compiled
    }
    fun parse(raw:String):Grammar{
        require(raw.toByteArray(Charsets.UTF_8).size<=GRAMMAR_LIMIT)
        val obj=ContractJson(raw,GRAMMAR_LIMIT).parse() as? Map<*,*>?:error("Expected a TextMate grammar object")
        val allowed=setOf("scopeName","name","fileTypes","patterns","repository","uuid","comment","information_for_contributors")
        require(obj.keys.all{it in allowed}){"Unsupported TextMate grammar fields"}
        val scope=obj["scopeName"] as? String?:error("Missing scopeName")
        require(scopeName.matches(scope))
        val label=(obj["name"] as? String?:scope)
        require(label.length in 1..80 && label.none{it.isISOControl()})
        val names=obj["fileTypes"] as? List<*>?:error("A local grammar needs fileTypes")
        require(names.size in 1..12)
        val extensions=names.map{
            val value=(it as? String?:error("Invalid file type")).lowercase(Locale.ROOT)
            require(extension.matches(value));value
        }
        require(extensions.distinct().size==extensions.size)
        val repo=if(obj.containsKey("repository"))obj["repository"] as? Map<*,*>?:error("Invalid repository") else emptyMap<Any,Any>()
        require(repo.size<=32 && repo.keys.all{it is String&&scopeName.matches(it)})
        var count=0
        fun expand(value:Any?,chain:Set<String>,depth:Int):List<Rule>{
            require(depth<=8 && ++count<=MAX_RULES){"Grammar expansion exceeds allowed rules or depth"}
            val rule=value as? Map<*,*>?:error("Expected rule object")
            require(rule.keys.all{it in setOf("include","match","begin","end","name","patterns","comment")}){"Unsupported rule field (captures, while or injections not supported)"}
            if(rule.containsKey("include")){
                require(rule.keys.all{it in setOf("include","comment")})
                val include=rule["include"] as? String?:error("Invalid include")
                require(include.startsWith("#")){"Only local repository includes are supported"}
                val key=include.drop(1)
                require(key !in chain && repo.containsKey(key)){"Missing or cyclic repository include"}
                return expand(repo[key],chain+key,depth+1)
            }
            if(!rule.containsKey("match")&&!rule.containsKey("begin")){
                require(rule.keys.all{it in setOf("patterns","comment")})
                val patterns=rule["patterns"] as? List<*>?:error("Empty rule")
                return patterns.flatMap{expand(it,chain,depth+1)}
            }
            val name=rule["name"] as? String?:error("A colored rule requires name")
            require(scopeName.matches(name))
            if(rule.containsKey("match")){
                require(rule.keys.all{it in setOf("match","name","comment")}){"A match rule cannot contain begin/end"}
                return listOf(Rule(name,pattern(rule["match"],false)))
            }
            require(rule.containsKey("end"))
            val patterns=if(rule.containsKey("patterns"))rule["patterns"] as? List<*>?:error("Invalid child patterns") else emptyList<Any>()
            return listOf(Rule(name,pattern(rule["begin"],false),pattern(rule["end"],true),patterns.flatMap{expand(it,chain,depth+1)}))
        }
        val patterns=obj["patterns"] as? List<*>?:error("Missing patterns")
        require(patterns.isNotEmpty())
        val rules=patterns.flatMap{expand(it,emptySet(),0)}
        require(rules.isNotEmpty())
        return Grammar(scope,label,extensions,rules,raw)
    }
    fun match(path:String):Grammar?{
        val file=path.replace('\\','/').substringAfterLast('/').lowercase(Locale.ROOT)
        return state.asSequence().flatMap{g->g.extensions.asSequence().map{g to it}}
            .filter{(_,ext)->file==ext||file.endsWith(".$ext")}.maxByOrNull{(_,ext)->ext.length}?.first
    }
    fun descriptions():List<String> = state.map{it.name+" · "+it.scope+" · "+it.extensions.joinToString()}
    fun current():List<Grammar> = state
    private fun checked(items:List<Grammar>):List<Grammar>{
        require(items.size<=6)
        require(items.map{it.scope}.distinct().size==items.size)
        require(items.flatMap{it.extensions}.let{it.distinct().size==it.size}){"A file type may belong to only one imported TextMate grammar"}
        return items
    }
    fun load(context:Context){
        val raw=context.getSharedPreferences(PREF,Context.MODE_PRIVATE).getString("items","[]")?:"[]"
        state=runCatching{
            val saved=ContractJson(raw,512*1024).parse() as? List<*>?:error("Invalid grammar store")
            checked(saved.map{parse(it as? String?:error("Invalid grammar"))})
        }.getOrElse{emptyList()}
    }
    fun save(context:Context,raw:String){
        val grammar=parse(raw)
        val next=checked(state.filterNot{it.scope==grammar.scope}+grammar)
        persist(context,next)
    }
    fun reset(context:Context)=persist(context,emptyList())
    private fun persist(context:Context,items:List<Grammar>){
        check(context.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit()
            .putString("items",JSONArray(items.map{it.raw}).toString()).commit()){"Could not persist TextMate grammar"}
        state=items
    }
    fun installForTest(items:List<Grammar>){state=checked(items)}
    private class Guard(private val text:String,private val budget:IntArray=intArrayOf(ACCESS_LIMIT),
                        private val from:Int=0,private val to:Int=text.length):CharSequence{
        override val length get()=to-from
        override fun get(index:Int):Char{
            require(index in 0 until length)
            check(--budget[0]>=0){"Grammar evaluation budget exceeded"}
            return text[from+index]
        }
        override fun subSequence(startIndex:Int,endIndex:Int):CharSequence{
            require(startIndex in 0..length&&endIndex in startIndex..length)
            return Guard(text,budget,from+startIndex,from+endIndex)
        }
        override fun toString()=text.substring(from,to)
    }
    private fun style(scope:String)=SpanStyle(color=when{
        scope.startsWith("comment")->SyntaxPalette.Comment
        scope.startsWith("string")->SyntaxPalette.String
        scope.startsWith("keyword")||scope.startsWith("storage")->SyntaxPalette.Keyword
        scope.startsWith("entity.name.function")||scope.startsWith("support.function")->SyntaxPalette.Function
        scope.startsWith("entity.name.type")||scope.startsWith("support.type")->SyntaxPalette.Type
        scope.startsWith("constant.numeric")->SyntaxPalette.Number
        scope.startsWith("constant")->SyntaxPalette.Constant
        scope.startsWith("entity.name.tag")->SyntaxPalette.Tag
        scope.startsWith("entity.other.attribute-name")->SyntaxPalette.Attribute
        scope.startsWith("variable") ->SyntaxPalette.Property
        else->SyntaxPalette.Markup
    })
    data class Hit(val rule:Rule,val start:Int,val end:Int)
    /** Null means budget/unsupported match failure; the caller uses normal lexer fallback. */
    fun render(grammar:Grammar,text:String):List<SyntaxHighlightSpan>?{
        if(text.length>160000)return null
        return try{
            val guarded=Guard(text)
            val output=mutableListOf<SyntaxHighlightSpan>()
            fun emit(start:Int,end:Int,scope:String?){
                if(scope==null||end<=start)return
                require(output.size<MAX_SPANS){"Too many TextMate spans"}
                output+=SyntaxHighlightSpan(start,end,style(scope))
            }
            fun locate(pattern:Pattern,from:Int,to:Int):Pair<Int,Int>?{
                val matcher=pattern.matcher(guarded).region(from,to).useAnchoringBounds(false)
                return if(matcher.find())matcher.start() to matcher.end() else null
            }
            var steps=0
            fun scan(rules:List<Rule>,from:Int,to:Int,outer:String?,stop:Pattern?,depth:Int):Int{
                require(depth<=8)
                var at=from
                while(at<to){
                    require(++steps<=MAX_SPANS*4){"Grammar evaluation step limit exceeded"}
                    val closing=stop?.let{locate(it,at,to)}
                    var hit:Hit?=null
                    for(rule in rules){
                        val result=locate(rule.begin,at,to)?:continue
                        if(hit==null||result.first<hit.start)hit=Hit(rule,result.first,result.second)
                        if(hit?.start==at)break
                    }
                    val selected=hit
                    if(closing!=null&&(selected==null||closing.first<=selected.start)){
                        emit(at,closing.first,outer)
                        emit(closing.first,closing.second,outer)
                        return closing.second
                    }
                    if(selected==null){emit(at,to,outer);return to}
                    require(selected.end>selected.start){"Zero-width rule is unsupported"}
                    emit(at,selected.start,outer)
                    val rule=selected.rule
                    val terminal=rule.end
                    emit(selected.start,selected.end,rule.scope)
                    at=if(terminal==null)selected.end else scan(rule.children,selected.end,to,rule.scope,terminal,depth+1)
                }
                return at
            }
            scan(grammar.rules,0,text.length,null,null,0)
            output
        }catch(error:Exception){null}catch(error:StackOverflowError){null}
    }
}
