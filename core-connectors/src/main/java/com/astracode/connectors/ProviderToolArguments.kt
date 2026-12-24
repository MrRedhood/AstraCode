package com.astracode.connectors

import org.json.JSONObject

/** Native tool arguments are executable inputs. Android org.json accepts several
 * extensions, so first verify a single bounded strict object and unique decoded
 * keys before converting to the existing shared JSONObject representation. */
internal fun strictProviderToolArguments(raw:String):JSONObject{
    if(raw.length !in 2..131072)throw AiProviderProtocolException("Tool arguments exceed the supported JSON limit")
    StrictToolObject(raw).validate()
    return try{JSONObject(raw)}catch(_:Exception){throw AiProviderProtocolException("Invalid tool arguments")}
}
private class StrictToolObject(private val raw:String){
    private var position=0
    private var nodes=0
    private fun fail():Nothing=throw AiProviderProtocolException("Invalid, ambiguous or excessively nested tool arguments")
    private fun peek()=raw.getOrNull(position)
    private fun whitespace(){
        while(true)when(peek()){
            ' ','\t','\r','\n'->position++
            else->return
        }
    }
    private fun take(character:Char):Boolean{
        whitespace()
        if(peek()!=character)return false
        position++
        return true
    }
    private fun expect(character:Char){if(!take(character))fail()}
    fun validate(){
        whitespace()
        if(peek()!='{')fail()
        value(0)
        whitespace()
        if(position!=raw.length)fail()
    }
    private fun value(depth:Int){
        if(depth>32||++nodes>8192)fail()
        whitespace()
        when(peek()?:fail()){
            '{'->objectValue(depth)
            '['->arrayValue(depth)
            '"'->string()
            't'->literal("true")
            'f'->literal("false")
            'n'->literal("null")
            '-',in '0'..'9'->number()
            else->fail()
        }
    }
    private fun objectValue(depth:Int){
        expect('{')
        if(take('}'))return
        val keys=HashSet<String>()
        while(true){
            if(++nodes>8192)fail()
            val key=string()
            if(!keys.add(key))fail()
            expect(':')
            value(depth+1)
            if(take('}'))return
            expect(',')
        }
    }
    private fun arrayValue(depth:Int){
        expect('[')
        if(take(']'))return
        while(true){
            value(depth+1)
            if(take(']'))return
            expect(',')
        }
    }
    private fun string():String{
        expect('"')
        val value=StringBuilder()
        while(true){
            val char=peek()?:fail()
            position++
            when{
                char=='"'->break
                char.code<32->fail()
                char!='\\'->value.append(char)
                else->{
                    val escaped=peek()?:fail()
                    position++
                    when(escaped){
                        '"','\\','/'->value.append(escaped)
                        'b'->value.append('\b')
                        'f'->value.append('\u000c')
                        'n'->value.append('\n')
                        'r'->value.append('\r')
                        't'->value.append('\t')
                        'u'->{
                            if(position+4>raw.length)fail()
                            var code=0
                            repeat(4){
                                val h=raw[position++]
                                val digit=when(h){in '0'..'9'->h-'0';in 'a'..'f'->h-'a'+10;in 'A'..'F'->h-'A'+10;else->fail()}
                                code=code*16+digit
                            }
                            value.append(code.toChar())
                        }
                        else->fail()
                    }
                }
            }
        }
        var i=0
        while(i<value.length){
            val char=value[i++]
            if(Character.isHighSurrogate(char)){
                if(i>=value.length||!Character.isLowSurrogate(value[i++]))fail()
            }else if(Character.isLowSurrogate(char))fail()
        }
        return value.toString()
    }
    private fun literal(text:String){
        if(!raw.startsWith(text,position))fail()
        position+=text.length
    }
    private fun digit()=peek()?.let{it in '0'..'9'}==true
    private fun number(){
        if(peek()=='-')position++
        if(peek()=='0'){
            position++
            if(digit())fail()
        }else{
            if(!digit())fail()
            while(digit())position++
        }
        if(peek()=='.'){
            position++
            if(!digit())fail()
            while(digit())position++
        }
        if(peek()=='e'||peek()=='E'){
            position++
            if(peek()=='+'||peek()=='-')position++
            if(!digit())fail()
            while(digit())position++
        }
    }
}
