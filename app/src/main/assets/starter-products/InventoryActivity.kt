package dev.astra.starter

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputFilter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

internal fun nextInventoryCount(quantity:Int,delta:Int):Int{
    require(quantity in 0..1000000&&delta in -1..1)
    return (quantity+delta).coerceIn(0,1000000)
}
class InventoryActivity:Activity(){
    private data class Item(val name:String,var quantity:Int)
    private val items=mutableListOf<Item>()
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        val prefs=getSharedPreferences("inventory",MODE_PRIVATE)
        val saved=runCatching{JSONArray(prefs.getString("items","[]")?:"[]")}.getOrDefault(JSONArray())
        for(i in 0 until minOf(saved.length(),100)){
            val row=saved.optJSONObject(i)?:continue;val name=row.optString("name").take(100);val quantity=row.optInt("quantity",-1)
            if(name.isNotBlank()&&quantity in 0..1000000&&items.none{it.name.equals(name,true)})items+=Item(name,quantity)
        }
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;val p=(16*resources.displayMetrics.density).toInt();setPadding(p,p,p,p)}
        root.addView(TextView(this).apply{text="Offline Inventory";textSize=25f})
        val nameInput=EditText(this).apply{hint="Item name";filters=arrayOf(InputFilter.LengthFilter(100))}
        root.addView(nameInput)
        val status=TextView(this);val rows=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        fun save(){
            val array=JSONArray();items.forEach{array.put(JSONObject().put("name",it.name).put("quantity",it.quantity))}
            prefs.edit().putString("items",array.toString()).apply()
            status.text=items.size.toString()+" items · "+items.sumOf{it.quantity.toLong()}+" units"
        }
        fun render(){
            rows.removeAllViews()
            items.forEach{item->
                val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
                val label=TextView(this).apply{text=item.name+" · "+item.quantity}
                row.addView(label,LinearLayout.LayoutParams(0,LinearLayout.LayoutParams.WRAP_CONTENT,1f))
                listOf(-1,1).forEach{delta->row.addView(Button(this).apply{
                    text=if(delta<0)"−" else "+";contentDescription=(if(delta<0)"Decrease " else "Increase ")+item.name
                    setOnClickListener{item.quantity=nextInventoryCount(item.quantity,delta);label.text=item.name+" · "+item.quantity;save()}
                })}
                rows.addView(row)
            }
            status.text=items.size.toString()+" items · "+items.sumOf{it.quantity.toLong()}+" units"
        }
        root.addView(Button(this).apply{text="Add item";setOnClickListener{
            val name=nameInput.text.toString().trim()
            if(name.isBlank()||items.any{it.name.equals(name,true)}||items.size>=100){nameInput.error="Enter a unique item; max 100";return@setOnClickListener}
            items+=Item(name,1);nameInput.setText("");save();render()
        }})
        root.addView(ScrollView(this).apply{addView(rows)},LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,0,1f))
        root.addView(status)
        root.addView(Button(this).apply{text="Remove zero-quantity items";setOnClickListener{
            AlertDialog.Builder(this@InventoryActivity).setTitle("Remove empty inventory items?")
                .setNegativeButton("Cancel",null).setPositiveButton("Remove"){_,_->items.removeAll{it.quantity==0};save();render()}.show()
        }})
        render();setContentView(root)
    }
}
