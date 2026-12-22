package app.morphe.patches.chmate

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

internal fun BytecodePatchContext.patchRelatedThreads(version: String) {
    val type=when(version){
        "0.8.10.191 dev"->"Lo/r8lambdaGCnF6WpW_bFarRe7yCX2B6KzQ;"
        "0.8.10.226 dev"->"Lo/Yhp5;"
        "0.8.10.242 dev"->"Ljp/syoboi/a2chMate/ui/threadlist/ThreadListFragment;"
        else->return
    }
    val method=mutableClassDefBy(type).methods.single {
        it.name=="onViewCreated" && it.parameterTypes==listOf("Landroid/view/View;","Landroid/os/Bundle;")
    }
    val exits=method.implementation!!.instructions.withIndex().filter{it.value.opcode==Opcode.RETURN_VOID}.map{it.index}
    check(exits.isNotEmpty()) { "Next-thread search view exits changed: $version" }
    exits.asReversed().forEach{method.addInstruction(it,
        "invoke-static/range {p0 .. p0}, Lapp/morphe/extension/chmate/RelatedThreads;->onSearch(Ljava/lang/Object;)V")}
    if(version in setOf("0.8.10.191 dev", "0.8.10.226 dev", "0.8.10.242 dev")){
        val response=mutableClassDefBy(if(version=="0.8.10.191 dev") "Lo/pa;"
            else "Ljp/syoboi/a2chMate/ui/reslist/ResListFragment;")
        val created=response.methods.single {
            it.name=="onViewCreated" && it.parameterTypes==listOf("Landroid/view/View;","Landroid/os/Bundle;")
        }
        val createExits=created.implementation!!.instructions.withIndex()
            .filter{it.value.opcode==Opcode.RETURN_VOID}.map{it.index}
        check(createExits.isNotEmpty()) { "$version response fragment view exits changed" }
        createExits.asReversed().forEach{created.addInstruction(it,
            "invoke-static/range {p0 .. p0}, Lapp/morphe/extension/chmate/RelatedThreads;->trackResponseFragment(Ljava/lang/Object;)V")}
        response.methods.singleOrNull{it.name=="onResume"&&it.parameterTypes.isEmpty()}?.let{resumed->
            resumed.implementation!!.instructions.withIndex().filter{it.value.opcode==Opcode.RETURN_VOID}
                .map{it.index}.asReversed().forEach{resumed.addInstruction(it,
                    "invoke-static/range {p0 .. p0}, Lapp/morphe/extension/chmate/RelatedThreads;->resumeResponseFragment(Ljava/lang/Object;)V")}
        }

        // Register the native command reached by both the update button and pull-to-refresh.
        val refreshCommand=response.methods.single {
            it.parameterTypes==listOf("I","Ljava/lang/Object;")&&it.returnType=="Z"&&it.implementation!=null
        }
        refreshCommand.addInstructions(0,
            "invoke-static/range {p0 .. p1}, Lapp/morphe/extension/chmate/RelatedThreads;->onThreadRefresh(Ljava/lang/Object;I)V")

        if(version=="0.8.10.226 dev"){
            val dropped=mutableClassDefBy("Lo/matchesSocketFactory;")
            val constructor=dropped.methods.single{it.name=="<init>"&&it.parameterTypes==listOf("Landroid/content/Context;")}
            val strings=constructor.implementation!!.instructions.withIndex().filter{(_,ins)->
                ((ins as? ReferenceInstruction)?.reference as? StringReference)?.string=="DAT落ち"
            }
            check(strings.size==1) { "226 native DAT-drop error marker changed (\${strings.size})" }
            val returns=constructor.implementation!!.instructions.withIndex()
                .filter{it.value.opcode==Opcode.RETURN_VOID}.map{it.index}
            check(returns.size==1) { "226 native DAT-drop error constructor changed" }
            // Capture Context before the constructor reuses parameter registers for strings.
            constructor.addInstruction(0,
                "invoke-static/range {p1 .. p1}, Lapp/morphe/extension/chmate/RelatedThreads;->onNativeDatDrop(Landroid/content/Context;)V")
        }
    }
    println("Related next-thread candidates: $version -> $type")
}
