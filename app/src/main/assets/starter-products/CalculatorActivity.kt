package dev.astra.starter

import android.app.Activity
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.math.BigDecimal
import java.math.MathContext

internal fun calculateDecimal(left:String,right:String,operation:String):String{
    val pattern=Regex("[-+]?[0-9]{1,40}(\\.[0-9]{1,30})?")
    require(pattern.matches(left)&&pattern.matches(right)){"Enter two bounded decimal numbers"}
    val a=BigDecimal(left);val b=BigDecimal(right)
    val value=when(operation){
        "+"->a.add(b)
        "-"->a.subtract(b)
        "×"->a.multiply(b)
        "÷"->{require(b.compareTo(BigDecimal.ZERO)!=0){"Cannot divide by zero"};a.divide(b,MathContext.DECIMAL128)}
        else->error("Unknown operation")
    }
    return value.stripTrailingZeros().toPlainString()
}
class CalculatorActivity:Activity(){
    private lateinit var left:EditText
    private lateinit var right:EditText
    private lateinit var result:TextView
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        val root=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;val p=(16*resources.displayMetrics.density).toInt();setPadding(p,p,p,p)}
        root.addView(TextView(this).apply{text="Offline Calculator";textSize=25f})
        fun number(hintText:String,key:String)=EditText(this).apply{
            hint=hintText;inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL
            filters=arrayOf(InputFilter.LengthFilter(72));setText(state?.getString(key).orEmpty())
        }
        left=number("First number","left");right=number("Second number","right")
        root.addView(left);root.addView(right)
        result=TextView(this).apply{text=state?.getString("result")?:"Choose an operation";textSize=22f}
        for(op in listOf("+","-","×","÷"))root.addView(Button(this).apply{
            text=op;contentDescription=when(op){"+"->"Add";"-"->"Subtract";"×"->"Multiply";else->"Divide"}
            setOnClickListener{this@CalculatorActivity.result.text=runCatching{calculateDecimal(this@CalculatorActivity.left.text.toString().trim(),this@CalculatorActivity.right.text.toString().trim(),op)}.getOrElse{it.message?:"Invalid input"}}
        })
        root.addView(result);setContentView(root)
    }
    override fun onSaveInstanceState(out:Bundle){
        out.putString("left",left.text.toString());out.putString("right",right.text.toString());out.putString("result",result.text.toString());super.onSaveInstanceState(out)
    }
}
