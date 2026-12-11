package app.morphe.patches.chmate

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val AUTH = "Lapp/morphe/extension/chmate/ExternalBoardAuth;"
private const val RELATED_THREADS = "Lapp/morphe/extension/chmate/RelatedThreads;"

internal fun BytecodePatchContext.patchExternalBoardAuth(version: String) {
    val jar = mutableClassDefBy("Lcom/franmontiel/persistentcookiejar/PersistentCookieJar;")
    val load = jar.methods.single { it.parameterTypes.size == 1 && it.returnType == "Ljava/util/List;" }
    val url = load.parameterTypes.single().toString()
    val save = jar.methods.single { it.returnType == "V" && it.parameterTypes.map(CharSequence::toString)==listOf(url,"Ljava/util/List;") }
    val persistor = mutableClassDefBy("Lcom/franmontiel/persistentcookiejar/persistence/SharedPrefsCookiePersistor;")
    val cookie = persistor.methods.single {
        it.returnType == "Ljava/lang/String;" && it.parameterTypes.size == 1
            && it.parameterTypes.single().toString().startsWith("Lo/")
    }.parameterTypes.single().toString()
    val parse = mutableClassDefBy(cookie).methods.single {
        it.accessFlags and 0x8 != 0 && it.returnType == cookie
            && it.parameterTypes.map(CharSequence::toString) == listOf(url,"Ljava/lang/String;")
    }
    jar.methods.remove(load)
    val original = MutableMethod(ImmutableMethod(jar.type,"haiagaruNativeAuthCookies",load.parameters,
        load.returnType,load.accessFlags,load.annotations,load.hiddenApiRestrictions,load.implementation))
    jar.methods.add(original)
    jar.methods.remove(save)
    val nativeSave=MutableMethod(ImmutableMethod(jar.type,"haiagaruNativeSaveAuthCookies",save.parameters,
        save.returnType,save.accessFlags,save.annotations,save.hiddenApiRestrictions,save.implementation))
    jar.methods.add(nativeSave)
    jar.methods.add(MutableMethod(ImmutableMethod(jar.type,save.name,save.parameters,save.returnType,
        save.accessFlags,save.annotations,save.hiddenApiRestrictions,
        ImmutableMethodImplementation(3,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            invoke-virtual {p0, p1, p2}, $nativeSave
            invoke-static {p1, p2}, $AUTH->received(Ljava/lang/Object;Ljava/util/List;)V
            return-void
        """.trimIndent())
    })
    jar.methods.add(MutableMethod(ImmutableMethod(jar.type,load.name,load.parameters,load.returnType,
        load.accessFlags,load.annotations,load.hiddenApiRestrictions,
        ImmutableMethodImplementation(3,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            invoke-static {p0}, $AUTH->rememberJar(Ljava/lang/Object;)V
            invoke-virtual {p0, p1}, $original
            move-result-object v0
            invoke-static {v0, p1}, $AUTH->cookies(Ljava/util/List;Ljava/lang/Object;)Ljava/util/List;
            move-result-object v0
            return-object v0
        """.trimIndent())
    })
    val extension = mutableClassDefBy(AUTH)
    val urlParse=mutableClassDefBy(url).methods.single {
        it.accessFlags and 0x8 != 0 && it.returnType==url && it.parameterTypes.map(CharSequence::toString)==listOf("Ljava/lang/String;")
    }
    val urlStub=extension.methods.single{it.name=="parseUrl"}
    extension.methods.remove(urlStub)
    extension.methods.add(MutableMethod(ImmutableMethod(urlStub.definingClass,urlStub.name,urlStub.parameters,
        urlStub.returnType,urlStub.accessFlags,urlStub.annotations,urlStub.hiddenApiRestrictions,
        ImmutableMethodImplementation(1,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            invoke-static {p0}, $urlParse
            move-result-object p0
            return-object p0
        """.trimIndent())
    })
    val old = extension.methods.single { it.name == "parseCookie" }
    extension.methods.remove(old)
    extension.methods.add(MutableMethod(ImmutableMethod(old.definingClass,old.name,old.parameters,
        old.returnType,old.accessFlags,old.annotations,old.hiddenApiRestrictions,
        ImmutableMethodImplementation(2,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            check-cast p0, $url
            invoke-static {p0, p1}, $parse
            move-result-object p0
            return-object p0
        """.trimIndent())
    })
    var observed = 0
    boundClassForEach("ExternalBoardAuthPatch:1") { cls ->
        if (!(cls.type.startsWith("Lo/") || cls.type.startsWith("Ljp/syoboi/"))) return@boundClassForEach
        val matches = cls.methods.flatMap { method ->
            method.implementation?.instructions?.withIndex()?.mapNotNull { (index,insn) ->
                val ref=(insn as? ReferenceInstruction)?.reference as? MethodReference ?: return@mapNotNull null
                val argument = when {
                    ref.name=="<init>" && ref.parameterTypes.firstOrNull()=="Ljava/lang/String;"
                        && ref.definingClass in setOf("Ljava/lang/Throwable;","Ljava/lang/Exception;",
                            "Ljava/lang/RuntimeException;","Ljava/io/IOException;") -> 1
                    ref.name=="setMessage" && ref.parameterTypes.map(CharSequence::toString)==listOf("Ljava/lang/CharSequence;")
                        && ref.definingClass.contains("AlertDialog") -> 1
                    ref.definingClass=="Landroid/webkit/WebView;" && ref.name=="loadDataWithBaseURL" -> 2
                    ref.definingClass=="Landroid/webkit/WebView;" && ref.name=="loadData" -> 1
                    else -> return@mapNotNull null
                }
                val register=when(insn){
                    is FiveRegisterInstruction -> listOf(insn.registerC,insn.registerD,insn.registerE,insn.registerF,insn.registerG)[argument]
                    is RegisterRangeInstruction -> insn.startRegister+argument
                    else -> error("Unknown auth error observer invocation")
                }
                Triple(method,index,register)
            }?.toList() ?: emptyList()
        }
        if(matches.isNotEmpty()) {
            val owner=mutableClassDefBy(cls)
            val postingErrorMethods=matches.map{it.first}.filter{method->
                method.implementation?.instructions?.any{instruction->
                    val ref=(instruction as? ReferenceInstruction)?.reference as? MethodReference
                    ref?.name=="setMessage"&&ref.definingClass.contains("AlertDialog")&&ref.definingClass.endsWith("\$Builder;")
                }==true
            }.toSet()
            postingErrorMethods.forEach{method->
                val target=owner.methods.single{it.name==method.name&&it.parameterTypes==method.parameterTypes&&it.returnType==method.returnType}
                val instructions=target.implementation!!.instructions.toList()
                val showSites=instructions.indices.filter{index->
                    val ref=(instructions[index] as? ReferenceInstruction)?.reference as? MethodReference
                    ref!=null&&ref.definingClass.endsWith("\$Builder;")&&ref.name=="show"&&ref.parameterTypes.isEmpty()
                        &&ref.returnType.endsWith("AlertDialog;")&&instructions.getOrNull(index+1)?.opcode?.name=="MOVE_RESULT_OBJECT"
                }
                showSites.asReversed().forEach{index->
                    val result=(instructions[index+1] as OneRegisterInstruction).registerA
                    target.addInstructions(index+2,"invoke-static/range {v$result .. v$result}, $RELATED_THREADS->onPostingErrorDialogShown(Landroid/app/Dialog;)V")
                }
            }
            matches.groupBy{it.first}.forEach { (method,sites) ->
                val target=owner.methods.single{it.name==method.name && it.parameterTypes==method.parameterTypes && it.returnType==method.returnType}
                sites.sortedByDescending{it.second}.forEach { (_,index,register)->
                    val instruction=target.implementation!!.instructions[index]
                    val reference=(instruction as? ReferenceInstruction)?.reference as? MethodReference
                    val stopperObserver=version=="0.8.10.226 dev"&&reference!=null&&reference.name=="setMessage"
                        &&reference.parameterTypes.map(CharSequence::toString)==listOf("Ljava/lang/CharSequence;")
                        &&reference.definingClass.contains("AlertDialog")
                    val hooks=buildString {
                        if(stopperObserver){
                            val receiver=when(instruction){
                                is FiveRegisterInstruction->instruction.registerC
                                is RegisterRangeInstruction->instruction.startRegister
                                else->error("Unknown AlertDialog.setMessage invocation")
                            }
                            if(instruction is FiveRegisterInstruction)
                                append("invoke-static {v$receiver, v$register}, $RELATED_THREADS->preparePostingErrorDialog(Ljava/lang/Object;Ljava/lang/CharSequence;)Ljava/lang/CharSequence;\n")
                            else
                                append("invoke-static/range {v$receiver .. v$register}, $RELATED_THREADS->preparePostingErrorDialog(Ljava/lang/Object;Ljava/lang/CharSequence;)Ljava/lang/CharSequence;\n")
                            append("move-result-object v$register\n")
                        }
                        append("invoke-static/range {v$register .. v$register}, $AUTH->observe(Ljava/lang/CharSequence;)V")
                    }
                    target.addInstructions(index,hooks)
                    observed++
                }
            }
        }
    }
    val editor = mutableClassDefBy(if(version=="0.8.10.191 dev")
        "Lo/p9ExternalSyntheticLambda6;" else "Ljp/syoboi/a2chMate/feature/resedit/ResEditFragment;")
    // All supported versions route the posting screen's inline error through
    // this String/boolean presenter. Observe it before TextView.setText.
    val inlineError = editor.methods.single { method ->
        method.returnType == "V" && method.accessFlags and 0x8 == 0 &&
            method.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;", "Z") &&
            method.implementation?.instructions?.any { instruction ->
                val ref = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                ref?.definingClass == "Landroid/widget/TextView;" && ref.name == "setText"
            } == true
    }
    inlineError.addInstructions(0,buildString {
        append("""
            invoke-static/range {p0 .. p1}, $RELATED_THREADS->onPostingError(Ljava/lang/Object;Ljava/lang/CharSequence;)V
        """.trimIndent()+"\n")
        append("invoke-static/range {p0 .. p1}, $AUTH->postingError(Ljava/lang/Object;Ljava/lang/CharSequence;)V")
    })
    if(version=="0.8.10.226 dev"){
        // In 226 the posting rejection is emitted as a Compose state event; it never calls
        // AlertDialog.Builder.setMessage. Observe the two native result callbacks instead.
        listOf("Ljp/syoboi/a2chMate/feature/resedit/ResEditFragment\$ActivityResult;",
            "Ljp/syoboi/a2chMate/feature/resedit/ResEditFragment\$setContentView;").forEach { callbackType ->
            val callback=mutableClassDefBy(callbackType)
            val result=callback.methods.single { method ->
                method.name=="e"&&method.returnType=="V"
                    &&method.parameterTypes.map(CharSequence::toString)==listOf("Ljava/lang/Object;")
            }
            check(callback.fields.any { it.type==editor.type }) { "Posting result fragment field missing: $callbackType" }
            result.addInstructions(0,"""
                invoke-static/range {p0 .. p1}, $RELATED_THREADS->onPostingErrorCallback(Ljava/lang/Object;Ljava/lang/Object;)V
            """.trimIndent())
        }
    }
    val pause = editor.methods.single { it.name=="onPause" && it.parameterTypes.isEmpty() }
    val saveDraft = pause.implementation!!.instructions.mapNotNull {
        (it as? ReferenceInstruction)?.reference as? MethodReference
    }.single { it.definingClass==editor.type && it.returnType=="V"
        && it.parameterTypes.map(CharSequence::toString)==listOf("Z") }
    // Native draft saving reads title, name, mail, body in that order on supported versions.
    // Bind to that exact title widget instead of guessing a resource name or scanning EditTexts.
    val draftInstructions = editor.methods.single { it.toString() == saveDraft.toString() }
        .implementation!!.instructions.toList()
    val titleRead = draftInstructions.indexOfFirst {
        val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
        ref?.definingClass == "Landroid/widget/EditText;" && ref.name == "getText"
    }
    check(titleRead >= 2) { "$version native draft title read missing" }
    val titleFields = draftInstructions.take(titleRead).mapNotNull {
        (it as? ReferenceInstruction)?.reference as? FieldReference
    }.takeLast(2)
    check(titleFields.size == 2 && titleFields[0].definingClass == editor.type
            && titleFields[1].definingClass == titleFields[0].type) { "$version native draft title binding changed" }
    val bodyRead = draftInstructions.indexOfLast {
        val ref = (it as? ReferenceInstruction)?.reference as? MethodReference
        ref?.definingClass == "Landroid/widget/EditText;" && ref.name == "getText"
    }
    check(bodyRead > titleRead) { "$version native draft body read missing" }
    val bodyFields = draftInstructions.take(bodyRead).mapNotNull {
        (it as? ReferenceInstruction)?.reference as? FieldReference
    }.takeLast(2)
    check(bodyFields.size == 2 && bodyFields[0].definingClass == editor.type
            && bodyFields[1].definingClass == bodyFields[0].type) { "$version native draft body binding changed" }
    editor.methods.add(MutableMethod(ImmutableMethod(editor.type,"haiagaruStockPostTitle",emptyList(),"Ljava/lang/String;",
        0x1,emptySet(),emptySet(),ImmutableMethodImplementation(2,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            iget-object v0, p0, ${titleFields[0]}
            iget-object v0, v0, ${titleFields[1]}
            invoke-virtual {v0}, Landroid/widget/EditText;->getText()Landroid/text/Editable;
            move-result-object v0
            invoke-virtual {v0}, Ljava/lang/Object;->toString()Ljava/lang/String;
            move-result-object v0
            return-object v0
        """.trimIndent())
    })
    editor.methods.add(MutableMethod(ImmutableMethod(editor.type,"haiagaruSetStockPostTitle",listOf(
        com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter("Ljava/lang/String;",emptySet(),null)),"V",
        0x1,emptySet(),emptySet(),ImmutableMethodImplementation(3,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            iget-object v0, p0, ${titleFields[0]}
            iget-object v0, v0, ${titleFields[1]}
            invoke-virtual {v0, p1}, Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V
            return-void
        """.trimIndent())
    })
    editor.methods.add(MutableMethod(ImmutableMethod(editor.type,"haiagaruStockPostBody",emptyList(),"Ljava/lang/String;",
        0x1,emptySet(),emptySet(),ImmutableMethodImplementation(2,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            iget-object v0, p0, ${bodyFields[0]}
            iget-object v0, v0, ${bodyFields[1]}
            invoke-virtual {v0}, Landroid/widget/EditText;->getText()Landroid/text/Editable;
            move-result-object v0
            invoke-virtual {v0}, Ljava/lang/Object;->toString()Ljava/lang/String;
            move-result-object v0
            return-object v0
        """.trimIndent())
    })
    editor.methods.add(MutableMethod(ImmutableMethod(editor.type,"haiagaruSetStockPostBody",listOf(
        com.android.tools.smali.dexlib2.immutable.ImmutableMethodParameter("Ljava/lang/String;",emptySet(),null)),"V",
        0x1,emptySet(),emptySet(),ImmutableMethodImplementation(3,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            iget-object v0, p0, ${bodyFields[0]}
            iget-object v0, v0, ${bodyFields[1]}
            invoke-virtual {v0, p1}, Landroid/widget/TextView;->setText(Ljava/lang/CharSequence;)V
            return-void
        """.trimIndent())
    })
    editor.methods.add(MutableMethod(ImmutableMethod(editor.type,"haiagaruSaveExternalDraft",emptyList(),"V",
        0x1,emptySet(),emptySet(),ImmutableMethodImplementation(2,emptyList(),emptyList(),emptyList()))).apply {
        addInstructions(0,"""
            const/4 v0, 0x0
            invoke-direct {p0, v0}, $saveDraft
            return-void
        """.trimIndent())
    })
    val editorResume=editor.methods.single { it.name=="onResume"&&it.parameterTypes.isEmpty()&&it.returnType=="V" }
    editorResume.addInstructions(0,"""
        invoke-static/range {p0 .. p0}, $RELATED_THREADS->onPostingEditorResumed(Ljava/lang/Object;)V
    """.trimIndent())
    val draftStore=when(version){
        "0.8.10.191 dev" -> Triple("Lo/n9;","Lo/n7;","d")
        "0.8.10.226 dev" -> Triple("Lo/getTileModeX;","Lo/setBorderWidth;","c")
        "0.8.10.242 dev" -> Triple("Lo/PackageSignatureVerifier;","Ljp/syoboi/a2chMate/postdata/PostData;","b")
        else -> null
    }
    if(draftStore!=null){
    val writer=mutableClassDefBy(draftStore.first).methods.single {
        it.name==draftStore.third && it.parameterTypes==listOf(draftStore.second) && it.returnType=="V"
    }
    check(writer.accessFlags and 0x8==0 && writer.implementation!!.registerCount>=3){"Native draft guard needs a local register: $version"}
    writer.addInstructionsWithLabels(0,"""
        invoke-static/range {p0 .. p1}, Lapp/morphe/extension/chmate/EmptyPostDrafts;->handle(Ljava/lang/Object;Ljava/lang/Object;)Z
        move-result v0
        if-eqz v0, :native_save
        return-void
    """.trimIndent(),ExternalLabel("native_save",writer.implementation!!.instructions.first()))
    }
    patchPostingOverflowMenu(version,"ExternalBoardAuth","board_auth")
    check(observed>0){"External board authentication error UI not found"}
    println("External board auth: native cookie bridge + $observed error UI observers ($version)")
}
