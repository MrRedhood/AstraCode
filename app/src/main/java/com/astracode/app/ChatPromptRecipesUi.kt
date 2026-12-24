package com.astracode.app

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.astracode.ui.theme.glass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class RecipeEditorSeed(val original:ChatPromptRecipe?,val title:String,val body:String)
private data class RecipeExpansion(val text:String?,val error:String?)
private fun recipeUiError(error:Exception,fallback:String):String =
    if(error is IllegalArgumentException||error is IllegalStateException)cleaned(error.message.orEmpty()).take(180).ifBlank{fallback}else fallback

@Composable
internal fun ChatPromptRecipesDialog(
    store:ChatPromptRecipeStore,currentDraft:String,allowInsert:Boolean,close:()->Unit,
    insert:(String)->Boolean,
){
    val scope=rememberCoroutineScope()
    var library by remember(store){mutableStateOf<List<ChatPromptRecipe>?>(null)}
    var loadError by remember(store){mutableStateOf(false)}
    var loading by remember(store){mutableStateOf(true)}
    var busy by remember(store){mutableStateOf(false)}
    var reload by remember(store){mutableIntStateOf(0)}
    var selected by remember(store){mutableStateOf<String?>(null)}
    var editor by remember(store){mutableStateOf<RecipeEditorSeed?>(null)}
    var confirmDelete by remember(store){mutableStateOf<ChatPromptRecipe?>(null)}
    var notice by remember(store){mutableStateOf("")}
    LaunchedEffect(store,reload){
        loading=true;loadError=false
        try{
            library=withContext(Dispatchers.IO){store.list()}
        }catch(cancel:CancellationException){throw cancel}
        catch(_:Exception){library=null;loadError=true;notice="Custom recipe storage could not be read. Built-in recipes remain available."}
        finally{loading=false}
    }
    fun save(seed:RecipeEditorSeed,title:String,body:String){
        if(busy||library==null||loading)return
        busy=true;notice=""
        scope.launch{
            try{
                val result=withContext(Dispatchers.IO){store.save(seed.original,title,body)}
                library=result.library;selected=result.recipe.id;editor=null
                notice="Recipe saved locally in this project."
            }catch(cancel:CancellationException){throw cancel}
            catch(error:Exception){notice=recipeUiError(error,"Recipe could not be saved. Existing recipes were kept.")}
            finally{busy=false}
        }
    }
    fun delete(recipe:ChatPromptRecipe){
        if(busy||library==null)return
        busy=true;notice=""
        scope.launch{
            try{library=withContext(Dispatchers.IO){store.delete(recipe)};selected=null;notice="Recipe removed; drafts and chats were kept."}
            catch(cancel:CancellationException){throw cancel}
            catch(error:Exception){notice=recipeUiError(error,"Recipe could not be removed.")}
            finally{busy=false}
        }
    }
    val current=selected?.let{id->(builtInChatPromptRecipes+library.orEmpty()).firstOrNull{it.id==id}}
    StudioWindow("Prompt recipes","Reusable offline drafts · no model requests",Icons.Outlined.BookmarkBorder,{if(!busy)close()}){
        Box(Modifier.fillMaxSize().testTag("chat-prompt-recipes")){
            when{
                editor!=null->{
                    val seed=requireNotNull(editor)
                    RecipeEditorView(seed,busy||loading||library==null,notice,
                        cancel={if(!busy){editor=null;notice=""}},save={title,body->save(seed,title,body)})
                }
                current!=null->RecipePreviewView(current,currentDraft,allowInsert&&!busy,notice,
                    back={selected=null;notice=""},edit=if(library!=null&&!loading){
                        {
                            notice=""
                            editor=if(current.builtIn)RecipeEditorSeed(null,current.title+" copy",current.body)
                                else RecipeEditorSeed(current,current.title,current.body)
                        }
                    }else null,
                    remove=if(!current.builtIn&&library!=null&&!busy)({confirmDelete=current})else null,
                    insert={value->
                        if(allowInsert&&!busy&&insert(value))true
                        else{notice="The current draft cannot accept this recipe. Keep it and shorten the draft before retrying.";false}
                    })
                else->RecipeDirectoryView(library,loading||busy,loadError,notice,currentDraft,
                    retry={if(!busy){notice="";reload++}},
                    newRecipe={editor=RecipeEditorSeed(null,"","");notice=""},
                    saveDraft={editor=RecipeEditorSeed(null,"My draft recipe",currentDraft);notice=""},
                    open={recipe->selected=recipe.id;notice=""})
            }
        }
    }
    confirmDelete?.let{recipe->
        AlertDialog(onDismissRequest={confirmDelete=null},title={Text("Remove custom recipe?")},
            text={Text(recipe.title+" will be removed from this project's recipe library. Existing drafts, chats and files are not changed.")},
            confirmButton={TextButton({confirmDelete=null;delete(recipe)},Modifier.testTag("chat-recipe-confirm-delete")){Text("Remove recipe")}},
            dismissButton={TextButton({confirmDelete=null}){Text("Cancel")}})
    }
}

@Composable
private fun RecipeDirectoryView(
    library:List<ChatPromptRecipe>?,busy:Boolean,loadError:Boolean,notice:String,currentDraft:String,
    retry:()->Unit,newRecipe:()->Unit,saveDraft:()->Unit,open:(ChatPromptRecipe)->Unit,
){
    var query by remember{mutableStateOf("")}
    val term=query.trim()
    val local=library.orEmpty().filter{it.title.contains(term,true)||it.body.contains(term,true)}
    val builtins=builtInChatPromptRecipes.filter{it.title.contains(term,true)||it.body.contains(term,true)}
    val canCreate=library!=null&&!busy&&library.size<MAX_CHAT_RECIPES
    val draftFits=remember(currentDraft){currentDraft.isNotBlank()&&currentDraft.length<=MAX_RECIPE_BODY&&currentDraft.toByteArray(Charsets.UTF_8).size<=8192}
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.fillMaxWidth().glass(radius=18).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text("Your project prompt library",style=MaterialTheme.typography.titleMedium)
            Note("Templates only prepare editable text. Nothing is silently inserted in requests, installed as a skill, or sent to a provider.")
            Text((library?.size?.toString()?:"—")+"/$MAX_CHAT_RECIPES custom · "+builtInChatPromptRecipes.size+" built-in recipes",
                style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.secondary)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(7.dp)){
                Button(newRecipe,Modifier.weight(1f).heightIn(min=48.dp).testTag("chat-recipe-new"),enabled=canCreate,
                    contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){Text("New recipe")}
                OutlinedButton(saveDraft,Modifier.weight(1f).heightIn(min=48.dp).testTag("chat-recipe-save-draft"),
                    enabled=canCreate&&draftFits,contentPadding=PaddingValues(horizontal=8.dp,vertical=6.dp)){Text("From draft")}
            }
            if(currentDraft.isNotBlank()&&!draftFits)Note("Current draft exceeds the recipe size limit; use a smaller draft excerpt without deleting the original.")
            if(library!=null&&library.size>=MAX_CHAT_RECIPES)Note("Custom recipe limit reached. Remove an unused recipe before creating another.")
        }
        OutlinedTextField(query,{query=boundedRecipeInput(it,120)},modifier=Modifier.fillMaxWidth().testTag("chat-recipe-search"),
            singleLine=true,label={Text("Find a recipe")},leadingIcon={Icon(Icons.Outlined.Search,null)},
            trailingIcon={if(query.isNotEmpty())IconButton({query=""}){Icon(Icons.Outlined.Close,"Clear search")}})
        if(notice.isNotBlank())Note(notice)
        if(loadError)TextButton(retry,Modifier.testTag("chat-recipe-retry"),enabled=!busy){Text("Retry custom library")}
        if(busy)LinearProgressIndicator(Modifier.fillMaxWidth().testTag("chat-recipe-directory-loading"))
        LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("chat-recipe-list"),
            contentPadding=PaddingValues(bottom=12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            // Do not mount the builtin rows before the initial encrypted library
            // arrives: inserting custom keys above an already-visible builtin key
            // would preserve that old lazy scroll anchor and hide new project recipes.
            if(library==null&&busy&&!loadError){
                item(key="reading-custom"){Note("Reading encrypted project recipes…")}
            }else{
                if(local.isNotEmpty()){
                    item(key="custom-heading"){SectionHeading("Project recipes")}
                    items(local,key=ChatPromptRecipe::id){recipe->RecipeTile(recipe){open(recipe)}}
                }else if(library!=null&&term.isBlank()){
                    item(key="custom-empty"){Note("No custom recipes yet. Create one or use a built-in starting point.")}
                }
                if(builtins.isNotEmpty()){
                    item(key="builtin-heading"){SectionHeading("Built-in starting points")}
                    items(builtins,key=ChatPromptRecipe::id){recipe->RecipeTile(recipe){open(recipe)}}
                }
                if(local.isEmpty()&&builtins.isEmpty())item(key="none"){Note("No recipes match this search.")}
            }
        }
    }
}

@Composable
private fun RecipeTile(recipe:ChatPromptRecipe,open:()->Unit){
    Surface(onClick=open,shape=MaterialTheme.shapes.large,color=MaterialTheme.colorScheme.surfaceContainer,
        modifier=Modifier.fillMaxWidth().testTag("chat-recipe-"+recipe.id)){
        Row(Modifier.fillMaxWidth().heightIn(min=78.dp).padding(12.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(10.dp)){
            Box(Modifier.size(44.dp).glass(radius=14),contentAlignment=Alignment.Center){
                Icon(if(recipe.builtIn)Icons.Outlined.AutoAwesome else Icons.Outlined.Bookmark,null,tint=MaterialTheme.colorScheme.secondary)
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                Text(recipe.title,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
                val count=remember(recipe.body){recipeVariables(recipe.body).size}
                Text((if(recipe.builtIn)"Built-in"else"Project recipe")+" · $count variable"+if(count==1)""else"s",
                    style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
                Text(recipe.body,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.Outlined.ChevronRight,null,tint=MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RecipeEditorView(seed:RecipeEditorSeed,busy:Boolean,notice:String,cancel:()->Unit,save:(String,String)->Unit){
    var title by remember(seed){mutableStateOf(seed.title)}
    var body by remember(seed){mutableStateOf(seed.body)}
    val valid=remember(title,body){runCatching{validateChatRecipe(title,body)}}
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            Text(if(seed.original==null)"Create project recipe"else"Edit project recipe",style=MaterialTheme.typography.titleLarge)
            Note("Use {{name}} to mark a required variable. Names start with a letter. Escape an opener with a backslash (\\{{name}}) for literal braces. Other braces stay unchanged.")
            OutlinedTextField(title,{title=boundedRecipeInput(it,MAX_RECIPE_TITLE)},modifier=Modifier.fillMaxWidth().testTag("chat-recipe-title"),
                enabled=!busy,singleLine=true,label={Text("Recipe name")})
            OutlinedTextField(body,{body=boundedRecipeInput(it,MAX_RECIPE_BODY)},modifier=Modifier.fillMaxWidth().testTag("chat-recipe-body"),
                enabled=!busy,minLines=5,maxLines=12,label={Text("Reusable prompt text")})
            Text("${body.length}/$MAX_RECIPE_BODY characters",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
            if(valid.isFailure)Note(valid.exceptionOrNull()?.message?:"Enter a valid recipe.")
            else{
                val names=remember(body){recipeVariables(body)}
                Note(if(names.isEmpty())"No variable fields."else"Variable fields: "+names.joinToString(", "))
            }
            Note("Custom templates are encrypted in app-private project storage. Recognized credential-like text is blocked; do not store passwords, keys or personal secrets.")
            if(notice.isNotBlank())Note(notice)
        }
        Row(Modifier.fillMaxWidth().padding(bottom=6.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)){
            OutlinedButton(cancel,Modifier.weight(1f).heightIn(min=48.dp),enabled=!busy){Text("Cancel")}
            Button({save(title,body)},Modifier.weight(1f).heightIn(min=48.dp).testTag("chat-recipe-save"),
                enabled=!busy&&valid.isSuccess){Text("Save recipe")}
        }
    }
}

@Composable
private fun RecipePreviewView(
    recipe:ChatPromptRecipe,currentDraft:String,allowInsert:Boolean,notice:String,
    back:()->Unit,edit:(()->Unit)?,remove:(()->Unit)?,insert:(String)->Boolean,
){
    val variables=remember(recipe.body){recipeVariables(recipe.body)}
    var values by remember(recipe.id,recipe.body){mutableStateOf(variables.associateWith{""})}
    var expansion by remember(recipe.id,recipe.body,values){mutableStateOf<RecipeExpansion?>(null)}
    LaunchedEffect(recipe.id,recipe.body,values){
        delay(70)
        val snapshot=values.toMap()
        expansion=withContext(Dispatchers.Default){
            try{RecipeExpansion(expandChatRecipe(recipe.body,snapshot),null)}
            catch(cancel:CancellationException){throw cancel}
            catch(error:IllegalArgumentException){RecipeExpansion(null,recipeUiError(error,"Invalid variable values."))}
            catch(_:Exception){RecipeExpansion(null,"Could not prepare this preview.")}
        }
    }
    val preview=expansion?.text
    val combined=preview?.let{appendChatRecipe(currentDraft,it)}
    Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(7.dp)){
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(5.dp)){
            TextButton(back,Modifier.heightIn(min=48.dp).testTag("chat-recipe-back")){Icon(Icons.Outlined.ArrowBack,null,Modifier.size(18.dp));Text(" Recipes")}
            if(edit!=null)TextButton(edit,Modifier.heightIn(min=48.dp).testTag("chat-recipe-edit")){Text(if(recipe.builtIn)"Customize copy"else"Edit")}
            if(remove!=null)TextButton(remove,Modifier.heightIn(min=48.dp).testTag("chat-recipe-delete")){Text("Remove")}
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(9.dp)){
            Text(recipe.title,style=MaterialTheme.typography.titleLarge)
            Column(Modifier.fillMaxWidth().glass(radius=14).padding(12.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                Text("Template",style=MaterialTheme.typography.titleSmall)
                SelectionContainer{Text(recipe.body,style=MaterialTheme.typography.bodySmall)}
            }
            variables.forEach{name->
                OutlinedTextField(values[name].orEmpty(),{value->values=values+(name to boundedRecipeInput(value,MAX_RECIPE_VALUE))},
                    label={Text(name)},minLines=1,maxLines=4,enabled=allowInsert,
                    modifier=Modifier.fillMaxWidth().testTag("chat-recipe-variable-"+name))
            }
            if(variables.isNotEmpty())Note("Values are kept only while this view is open and are never stored with the recipe.")
            SectionHeading("Exact expanded preview")
            when{
                expansion==null->Note("Checking this local preview…")
                preview==null->Note(expansion?.error?:"Fill required variable fields.")
                else->{
                    Text("${preview.length} characters · ${preview.toByteArray(Charsets.UTF_8).size} UTF-8 bytes",
                        style=MaterialTheme.typography.labelMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
                    RecipePreviewPages(preview)
                }
            }
            if(notice.isNotBlank())Note(notice)
            if(preview!=null&&combined==null)Note("The combined draft would exceed 30,000 characters. Shorten your existing draft or the variable fields; nothing will be trimmed automatically.")
        }
        Column(Modifier.fillMaxWidth().glass(radius=16).padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Note(if(currentDraft.isEmpty())"Inserts into your empty composer. Review before sending."
                else "Appends after your existing draft without replacing it. Nothing is sent automatically.")
            if(combined!=null)Text("Resulting draft · ${combined.length} characters",style=MaterialTheme.typography.labelSmall)
            Button({preview?.let(insert)},Modifier.fillMaxWidth().heightIn(min=48.dp).testTag("chat-recipe-insert"),
                enabled=allowInsert&&preview!=null&&combined!=null){
                Icon(Icons.Outlined.EditNote,null,Modifier.size(19.dp));Spacer(Modifier.width(6.dp));Text(if(currentDraft.isEmpty())"Insert into draft"else"Append to draft")
            }
        }
    }
}

@Composable
private fun RecipePreviewPages(preview:String){
    val pages=remember(preview){chatTextPages(preview,6_000)}
    var page by remember(preview){mutableIntStateOf(0)}
    val visible=remember(preview,page){chatPageText(preview,pages[page])}
    Column(Modifier.fillMaxWidth().glass(radius=14).padding(12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        SelectionContainer{Text(visible,style=MaterialTheme.typography.bodyMedium,modifier=Modifier.testTag("chat-recipe-preview"))}
        if(pages.size>1)Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(6.dp)){
            TextButton({page--},enabled=page>0){Text("Previous")}
            Text("Page ${page+1}/${pages.size}",Modifier.weight(1f),style=MaterialTheme.typography.labelSmall)
            TextButton({page++},enabled=page<pages.lastIndex){Text("Next")}
        }
    }
}
