/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.patches.twitter.video.swipegesture

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patches.twitter.shared.Constants.COMPATIBILITY_X
import app.morphe.util.indexOfFirstInstructionReversedOrThrow
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val CONTROLLER_CLASS =
    "Lapp/morphe/extension/xgestures/XVideoSwipeController;"
private const val SETTINGS_CLASS =
    "Lapp/morphe/extension/xgestures/XVideoSwipeSettings;"

private const val SEEKBAR_TYPE = "Landroid/widget/SeekBar;"
private const val MOTION_EVENT_TYPE = "Landroid/view/MotionEvent;"
private const val SETTINGS_ROOT_FRAGMENT_TYPE =
    "Lcom/twitter/app/settings/SettingsRootCompatFragment;"
private const val PREFERENCE_FRAGMENT_COMPAT_TYPE =
    "Landroidx/preference/PreferenceFragmentCompat;"
private const val PREFERENCE_SCREEN_TYPE =
    "Landroidx/preference/PreferenceScreen;"
private const val PREFERENCE_GROUP_TYPE =
    "Landroidx/preference/PreferenceGroup;"
private const val PREFERENCE_TYPE =
    "Landroidx/preference/Preference;"
private const val PREF_ENTRY_KEY = "x_video_swipe_settings"

private val VIDEO_ACTIVITY_TYPES = listOf(
    "Lcom/twitter/app/gallery/GalleryActivity;",
    "Lcom/twitter/explore/immersivemediaplayer/ui/activity/ImmersiveMediaPlayerActivity;",
    "Lcom/twitter/android/av/AVMediaPlayerActivity;",
    "Lcom/twitter/android/broadcast/fullscreen/BroadcastFullscreenActivity;",
)

private fun Field.toSmaliRef(): String = "$definingClass->$name:$type"

private fun FieldReference.toSmaliRef(): String = "$definingClass->$name:$type"

private fun Method.toSmaliRef(): String =
    "$definingClass->$name(${parameterTypes.joinToString("")})$returnType"

private fun Method.containsString(needle: String): Boolean =
    implementation?.instructions?.any { inst ->
        inst is ReferenceInstruction &&
            (inst.reference as? StringReference)?.string == needle
    } == true

private fun hookProgressController(
    fingerprint: Fingerprint,
    controlViewType: String,
): Boolean {
    if (fingerprint.methodOrNull == null) {
        return false
    }

    val classDef = fingerprint.classDef
    val method = fingerprint.method
    val registerCount = method.implementation?.registerCount
        ?: throw PatchException("Progress update method has no implementation: $method")
    if (registerCount < 7) {
        throw PatchException("Not enough registers ($registerCount) in $method")
    }

    val controlViewField = classDef.fields.firstOrNull { it.type == controlViewType }
        ?: throw PatchException("Missing control view field ($controlViewType) on ${classDef.type}")
    val seekBarField = classDef.fields.firstOrNull { it.type == SEEKBAR_TYPE }
        ?: throw PatchException("Missing SeekBar field on ${classDef.type}")
    val playerField = classDef.fields.firstOrNull { field ->
        classDefByOrNull(field.type)?.methods?.any { m ->
            m.name == "seekTo" && m.parameterTypes == listOf("J") && m.returnType == "V"
        } == true
    } ?: throw PatchException("Missing AVPlayerAttachment field with seekTo(J)V on ${classDef.type}")

    val positionField = fingerprint.instructionMatches[0].fieldReference
    val durationField = fingerprint.instructionMatches[1].fieldReference

    method.addInstructions(
        0,
        """
            if-eqz p1, :x_swipe_continue
            iget-object v0, p0, ${controlViewField.toSmaliRef()}
            iget-object v1, p0, ${seekBarField.toSmaliRef()}
            iget-object v2, p0, ${playerField.toSmaliRef()}
            invoke-static { v0, v1, v2, p0 }, $CONTROLLER_CLASS->bindPlayer(Landroid/view/View;Landroid/widget/SeekBar;Ljava/lang/Object;$SEEKBAR_CHANGE_LISTENER_TYPE)V
            iget-wide v1, p1, ${positionField.toSmaliRef()}
            iget-wide v3, p1, ${durationField.toSmaliRef()}
            invoke-static { v0, v1, v2, v3, v4 }, $CONTROLLER_CLASS->onProgressUpdate(Landroid/view/View;JJ)Z
            move-result v0
            if-eqz v0, :x_swipe_continue
            return-void
            :x_swipe_continue
            nop
        """
    )
    return true
}

private fun hookActivityDispatchTouchEvent(activityType: String): Boolean {
    if (classDefByOrNull(activityType) == null) {
        return false
    }

    val mutableActivity = mutableClassDefBy(activityType)
    val existing = mutableActivity.methods.firstOrNull {
        it.name == "dispatchTouchEvent" &&
            it.parameterTypes == listOf(MOTION_EVENT_TYPE) &&
            it.returnType == "Z"
    }

    if (existing != null) {
        existing.setName("patch_originalDispatchTouchEvent")
        mutableActivity.addMethod(
            name = "dispatchTouchEvent",
            accessFlags = listOf(AccessFlags.PUBLIC),
            returnType = "Z",
            parameters = listOf(MOTION_EVENT_TYPE),
            smali = """
                invoke-static { p0, p1 }, $CONTROLLER_CLASS->onDispatchTouchEvent(Landroid/app/Activity;Landroid/view/MotionEvent;)I
                move-result v0
                if-eqz v0, :pass
                const/4 v1, 0x1
                if-ne v0, v1, :cancel_super
                return v1
                :cancel_super
                invoke-static { p1 }, $CONTROLLER_CLASS->createCancelEvent(Landroid/view/MotionEvent;)Landroid/view/MotionEvent;
                move-result-object v0
                invoke-virtual { p0, v0 }, $existing
                invoke-virtual { v0 }, Landroid/view/MotionEvent;->recycle()V
                return v1
                :pass
                invoke-virtual { p0, p1 }, $existing
                move-result v0
                return v0
            """
        )
        return true
    }

    val superClass = mutableActivity.superclass
        ?: throw PatchException("Missing superclass on $activityType")

    mutableActivity.addMethod(
        name = "dispatchTouchEvent",
        accessFlags = listOf(AccessFlags.PUBLIC),
        returnType = "Z",
        parameters = listOf(MOTION_EVENT_TYPE),
        smali = """
            invoke-static { p0, p1 }, $CONTROLLER_CLASS->onDispatchTouchEvent(Landroid/app/Activity;Landroid/view/MotionEvent;)I
            move-result v0
            if-eqz v0, :pass
            const/4 v1, 0x1
            if-ne v0, v1, :cancel_super
            return v1
            :cancel_super
            invoke-static { p1 }, $CONTROLLER_CLASS->createCancelEvent(Landroid/view/MotionEvent;)Landroid/view/MotionEvent;
            move-result-object v0
            invoke-super { p0, v0 }, $superClass->dispatchTouchEvent(Landroid/view/MotionEvent;)Z
            invoke-virtual { v0 }, Landroid/view/MotionEvent;->recycle()V
            return v1
            :pass
            invoke-super { p0, p1 }, $superClass->dispatchTouchEvent(Landroid/view/MotionEvent;)Z
            move-result v0
            return v0
        """
    )
    return true
}

private fun resolvePreferenceScreenFieldChain(onCreatePreferences: Method): Pair<String, String> {
    val instructions = onCreatePreferences.implementation?.instructions?.toList().orEmpty()
    for (i in 0 until instructions.size - 1) {
        val first = instructions[i]
        val second = instructions[i + 1]
        if (first.opcode == Opcode.IGET_OBJECT && second.opcode == Opcode.IGET_OBJECT) {
            val mgrRef = (first as ReferenceInstruction).reference as? FieldReference ?: continue
            val scrRef = (second as ReferenceInstruction).reference as? FieldReference ?: continue
            if (mgrRef.definingClass == PREFERENCE_FRAGMENT_COMPAT_TYPE &&
                scrRef.definingClass == mgrRef.type &&
                scrRef.type == PREFERENCE_SCREEN_TYPE
            ) {
                return mgrRef.toSmaliRef() to scrRef.toSmaliRef()
            }
        }
    }

    val prefFragmentClass = classDefByOrNull(PREFERENCE_FRAGMENT_COMPAT_TYPE)
        ?: throw PatchException("Missing $PREFERENCE_FRAGMENT_COMPAT_TYPE")
    for (mgrField in prefFragmentClass.fields) {
        if (AccessFlags.STATIC.isSet(mgrField.accessFlags)) continue
        val mgrClass = classDefByOrNull(mgrField.type) ?: continue
        val scrField = mgrClass.fields.firstOrNull {
            !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == PREFERENCE_SCREEN_TYPE
        }
        if (scrField != null) {
            return mgrField.toSmaliRef() to scrField.toSmaliRef()
        }
    }
    throw PatchException("Could not resolve PreferenceFragmentCompat -> PreferenceScreen field chain.")
}

private fun hookXSettingsScreen() {
    if (classDefByOrNull(SETTINGS_ROOT_FRAGMENT_TYPE) == null) {
        throw PatchException("Missing $SETTINGS_ROOT_FRAGMENT_TYPE")
    }
    val prefClass = classDefByOrNull(PREFERENCE_TYPE)
        ?: throw PatchException("Missing $PREFERENCE_TYPE")
    val prefGroupClass = classDefByOrNull(PREFERENCE_GROUP_TYPE)
        ?: throw PatchException("Missing $PREFERENCE_GROUP_TYPE")

    val settingsClass = mutableClassDefBy(SETTINGS_ROOT_FRAGMENT_TYPE)

    val onCreatePreferences = settingsClass.methods.firstOrNull {
        it.parameterTypes == listOf("Landroid/os/Bundle;", "Ljava/lang/String;") &&
            it.returnType == "V"
    } ?: throw PatchException("Missing onCreatePreferences(Bundle, String) on $SETTINGS_ROOT_FRAGMENT_TYPE")

    val onPreferenceClick = settingsClass.methods.firstOrNull {
        it.parameterTypes == listOf(PREFERENCE_TYPE) && it.returnType == "Z"
    } ?: throw PatchException("Missing onPreferenceClick(Preference) on $SETTINGS_ROOT_FRAGMENT_TYPE")

    val createRegs = onCreatePreferences.implementation?.registerCount
        ?: throw PatchException("onCreatePreferences has no implementation")
    if (createRegs < 7) {
        throw PatchException("Not enough registers ($createRegs) in $onCreatePreferences")
    }
    val clickRegs = onPreferenceClick.implementation?.registerCount
        ?: throw PatchException("onPreferenceClick has no implementation")
    if (clickRegs < 5) {
        throw PatchException("Not enough registers ($clickRegs) in $onPreferenceClick")
    }

    val hasPrefContextCtor = prefClass.methods.any {
        it.name == "<init>" &&
            it.parameterTypes == listOf("Landroid/content/Context;") &&
            it.returnType == "V"
    }
    if (!hasPrefContextCtor) {
        throw PatchException("Missing Preference(Context) constructor on $PREFERENCE_TYPE")
    }

    val charSeqSetters = prefClass.methods.filter {
        AccessFlags.PUBLIC.isSet(it.accessFlags) &&
            !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes == listOf("Ljava/lang/CharSequence;") &&
            it.returnType == "V"
    }
    val prefSetSummaryMethod = charSeqSetters.firstOrNull {
        it.containsString("Preference already has a SummaryProvider set.")
    } ?: throw PatchException("Could not resolve Preference.setSummary(CharSequence)")
    val prefSetTitleMethod = charSeqSetters.firstOrNull { it != prefSetSummaryMethod }
        ?: throw PatchException("Could not resolve Preference.setTitle(CharSequence)")

    val prefGroupAddMethod = prefGroupClass.methods.firstOrNull {
        AccessFlags.PUBLIC.isSet(it.accessFlags) &&
            !AccessFlags.STATIC.isSet(it.accessFlags) &&
            it.parameterTypes == listOf(PREFERENCE_TYPE) &&
            (it.returnType == "V" || it.returnType == "Z") &&
            it.containsString("Found duplicated key: \"")
    } ?: throw PatchException("Could not resolve PreferenceGroup.addPreference(Preference)")

    val (prefManagerFieldRef, prefScreenFieldRef) = resolvePreferenceScreenFieldChain(onCreatePreferences)

    val prefKeyFieldRef = onPreferenceClick.implementation?.instructions
        ?.firstOrNull { inst ->
            inst.opcode == Opcode.IGET_OBJECT &&
                ((inst as ReferenceInstruction).reference as? FieldReference)?.let {
                    it.definingClass == PREFERENCE_TYPE && it.type == "Ljava/lang/String;"
                } == true
        }
        ?.let { ((it as ReferenceInstruction).reference as FieldReference).toSmaliRef() }
        ?: prefGroupAddMethod.implementation?.instructions
            ?.firstOrNull { inst ->
                inst.opcode == Opcode.IGET_OBJECT &&
                    ((inst as ReferenceInstruction).reference as? FieldReference)?.let {
                        it.definingClass == PREFERENCE_TYPE && it.type == "Ljava/lang/String;"
                    } == true
            }
            ?.let { ((it as ReferenceInstruction).reference as FieldReference).toSmaliRef() }
        ?: throw PatchException("Could not resolve Preference.key String field")

    val prefClickListenerFieldRef = onCreatePreferences.implementation?.instructions
        ?.firstOrNull { inst ->
            inst.opcode == Opcode.IPUT_OBJECT &&
                ((inst as ReferenceInstruction).reference as? FieldReference)?.let {
                    it.definingClass == PREFERENCE_TYPE && it.type in settingsClass.interfaces
                } == true
        }
        ?.let { ((it as ReferenceInstruction).reference as FieldReference).toSmaliRef() }
        ?: settingsClass.interfaces
            .firstOrNull { it.startsWith("Landroidx/preference/Preference\$") }
            ?.let { listenerInterface ->
                prefClass.fields.firstOrNull {
                    !AccessFlags.STATIC.isSet(it.accessFlags) && it.type == listenerInterface
                }?.toSmaliRef()
            }
        ?: throw PatchException("Could not resolve Preference.onPreferenceClickListener field")

    val returnVoidIndex = onCreatePreferences.indexOfFirstInstructionReversedOrThrow(Opcode.RETURN_VOID)
    onCreatePreferences.addInstructions(
        returnVoidIndex,
        """
            move-object/from16 v0, p0
            invoke-virtual { v0 }, Landroidx/fragment/app/Fragment;->getContext()Landroid/content/Context;
            move-result-object v1
            if-eqz v1, :x_swipe_settings_done
            iget-object v2, v0, $prefManagerFieldRef
            if-eqz v2, :x_swipe_settings_done
            iget-object v2, v2, $prefScreenFieldRef
            if-eqz v2, :x_swipe_settings_done
            new-instance v3, $PREFERENCE_TYPE
            invoke-direct { v3, v1 }, $PREFERENCE_TYPE-><init>(Landroid/content/Context;)V
            const-string v0, "$PREF_ENTRY_KEY"
            iput-object v0, v3, $prefKeyFieldRef
            invoke-static { v1 }, $SETTINGS_CLASS->getEntryTitle(Landroid/content/Context;)Ljava/lang/String;
            move-result-object v0
            invoke-virtual { v3, v0 }, ${prefSetTitleMethod.toSmaliRef()}
            invoke-static { v1 }, $SETTINGS_CLASS->getEntrySummary(Landroid/content/Context;)Ljava/lang/String;
            move-result-object v0
            invoke-virtual { v3, v0 }, ${prefSetSummaryMethod.toSmaliRef()}
            move-object/from16 v0, p0
            iput-object v0, v3, $prefClickListenerFieldRef
            invoke-virtual { v2, v3 }, ${prefGroupAddMethod.toSmaliRef()}
            :x_swipe_settings_done
            nop
        """
    )

    onPreferenceClick.addInstructions(
        0,
        """
            move-object/from16 v1, p1
            if-eqz v1, :x_swipe_pref_continue
            iget-object v0, v1, $prefKeyFieldRef
            const-string v2, "$PREF_ENTRY_KEY"
            invoke-virtual { v2, v0 }, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
            move-result v0
            if-eqz v0, :x_swipe_pref_continue
            move-object/from16 v0, p0
            invoke-virtual { v0 }, Landroidx/fragment/app/Fragment;->getContext()Landroid/content/Context;
            move-result-object v0
            const-string v2, "${prefSetSummaryMethod.name}"
            invoke-static { v0, v1, v2 }, $SETTINGS_CLASS->openSettingsDialog(Landroid/content/Context;Ljava/lang/Object;Ljava/lang/String;)V
            const/4 v0, 0x1
            return v0
            :x_swipe_pref_continue
            nop
        """
    )
}

val videoSwipeGesturePatch = patch(
    name = "Video swipe to seek",
    description = "Keeps native horizontal swipe in the top zone of X video players and turns horizontal swipe in the bottom zone into seek-on-release driving X's native progress bar and timestamp, with configurable settings in X Settings.",
) {
    compatibleWith(COMPATIBILITY_X)

    extendWith("extensions/x-gestures/x-gestures.mpe")

    execute {
        val hookedStandard = hookProgressController(
            StandardVideoProgressUpdateFingerprint,
            VIDEO_CONTROL_VIEW_TYPE
        )
        val hookedImmersive = hookProgressController(
            ImmersiveVideoProgressUpdateFingerprint,
            IMMERSIVE_SCRUBBER_VIEW_TYPE
        )
        if (!hookedStandard && !hookedImmersive) {
            throw PatchException("Could not match any X video progress controller.")
        }

        val hookedActivities = VIDEO_ACTIVITY_TYPES.count(::hookActivityDispatchTouchEvent)
        if (hookedActivities == 0) {
            throw PatchException("Could not find any X video player Activity to hook.")
        }

        hookXSettingsScreen()
    }
}
