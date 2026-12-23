package com.astracode.app

import kotlin.random.Random
import java.util.Locale

internal enum class OfflineSyntheticKind { ID, NAME, EMAIL, INTEGER, DECIMAL, BOOLEAN, CHOICE }
internal data class OfflineSyntheticField(val name:String,val kind:OfflineSyntheticKind,
    val minimum:Int=0,val maximum:Int=100,val choices:List<String> = emptyList()){
    init{
        require(offlineDbIdent.matches(name))
        require(minimum in -1_000_000..1_000_000 && maximum in minimum..1_000_000)
        require(choices.size<=20 && choices.all{it.length in 1..120 && it.none(Char::isISOControl) && cleaned(it)==it})
        require(kind!=OfflineSyntheticKind.CHOICE || choices.isNotEmpty())
    }
}
internal val defaultOfflineSyntheticFields=listOf(
    OfflineSyntheticField("id",OfflineSyntheticKind.ID),
    OfflineSyntheticField("name",OfflineSyntheticKind.NAME),
    OfflineSyntheticField("email",OfflineSyntheticKind.EMAIL),
    OfflineSyntheticField("score",OfflineSyntheticKind.INTEGER),
    OfflineSyntheticField("status",OfflineSyntheticKind.CHOICE,choices=listOf("active","inactive"))
)
internal fun syntheticOfflineRows(seed:Int,count:Int,fields:List<OfflineSyntheticField>):OfflineDbGrid{
    require(count in 1..200 && fields.size in 1..16 && fields.map{it.name.lowercase()}.distinct().size==fields.size)
    val random=Random(seed)
    val rows=List(count){row->
        val ordinal=row+1
        fields.map{field->
            when(field.kind){
                OfflineSyntheticKind.ID->ordinal.toString()
                OfflineSyntheticKind.NAME->"Synthetic User "+ordinal
                OfflineSyntheticKind.EMAIL->"test"+ordinal+"@example.invalid"
                OfflineSyntheticKind.INTEGER->random.nextInt(field.minimum,field.maximum+1).toString()
                OfflineSyntheticKind.DECIMAL->String.format(Locale.ROOT,"%.2f",random.nextInt(field.minimum,field.maximum+1)/100.0)
                OfflineSyntheticKind.BOOLEAN->random.nextBoolean().toString()
                OfflineSyntheticKind.CHOICE->field.choices[random.nextInt(field.choices.size)]
            }
        }
    }
    val types=fields.map{field->when(field.kind){
        OfflineSyntheticKind.ID,OfflineSyntheticKind.INTEGER,OfflineSyntheticKind.DECIMAL->OfflineCellKind.NUMBER
        OfflineSyntheticKind.BOOLEAN->OfflineCellKind.BOOLEAN
        else->OfflineCellKind.STRING
    }}
    return OfflineDbGrid(fields.map{it.name},rows,jsonKinds=List(count){types})
}
