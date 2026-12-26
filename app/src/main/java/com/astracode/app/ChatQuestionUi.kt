package com.astracode.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Inside the one persisted assistant reply, separate from tool approvals.
 * The callback only prepares a user draft; the ordinary Send flow is unchanged. */
@Composable
internal fun ChatUserQuestionCard(question:ChatUserQuestion,onAnswer:((String)->Boolean)?){
    val identity=question.referenceText()
    var answer by rememberSaveable(identity){mutableStateOf("")}
    var later by rememberSaveable(identity){mutableStateOf(false)}
    var inserted by rememberSaveable(identity){mutableStateOf<String?>(null)}
    val focus=LocalFocusManager.current
    val keyboard=LocalSoftwareKeyboardController.current
    fun use(value:String){
        if(onAnswer?.invoke(value)==true){
            inserted=value
            focus.clearFocus()
            keyboard?.hide()
        }
    }
    Column(Modifier.fillMaxWidth().chatPane(14,true).padding(10.dp).testTag("chat-user-question"),
        verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            Icon(Icons.Outlined.Forum,null,Modifier.size(19.dp),tint=MaterialTheme.colorScheme.primary)
            Text("Question from AI",Modifier.weight(1f),style=MaterialTheme.typography.titleSmall)
        }
        Text(question.question,style=MaterialTheme.typography.bodyMedium,
            modifier=Modifier.fillMaxWidth().testTag("chat-user-question-text"))
        if(onAnswer==null){
            // A historical/inherited message must not replace a newer composer.
            question.options.forEach{Text("• $it",style=MaterialTheme.typography.bodySmall)}
            Text("Answer controls are available on the latest active question.",style=MaterialTheme.typography.labelSmall,
                color=MaterialTheme.colorScheme.onSurfaceVariant)
        }else if(later){
            TextButton({later=false},Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-question-resume")){
                Text("Answer question")
            }
        }else{
            if(question.options.isNotEmpty()){
                question.options.forEachIndexed{index,option->
                    OutlinedButton({use(option)},Modifier.fillMaxWidth().heightIn(min=48.dp)
                        .testTag("chat-question-option-$index")){
                        Text(option,Modifier.fillMaxWidth(),textAlign=TextAlign.Start)
                    }
                }
                Text("Or reply in your own words using the composer.",style=MaterialTheme.typography.labelSmall)
            }else{
                OutlinedTextField(answer,{if(it.length<=3_000){answer=it;inserted=null}},
                    Modifier.fillMaxWidth().testTag("chat-question-answer"),label={Text("Your answer")},
                    minLines=1,maxLines=5)
                Button({use(answer)},Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-question-use-answer"),
                    enabled=answer.isNotBlank()){Text("Use answer")}
            }
            if(inserted!=null)Text("Answer added to the draft. Review it and tap Send.",
                style=MaterialTheme.typography.labelSmall,modifier=Modifier.testTag("chat-question-inserted"))
            TextButton({
                later=true
                focus.clearFocus()
                keyboard?.hide()
            },Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-question-later")){
                Text("Answer later")
            }
        }
    }
}
