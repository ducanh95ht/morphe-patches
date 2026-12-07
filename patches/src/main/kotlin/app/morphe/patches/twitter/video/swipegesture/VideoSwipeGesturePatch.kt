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
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Field
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/xgestures/XVideoSwipeController;"

private const val SEEKBAR_TYPE = "Landroid/widget/SeekBar;"
private const val MOTION_EVENT_TYPE = "Landroid/view/MotionEvent;"

private val VIDEO_ACTIVITY_TYPES = listOf(
    "Lcom/twitter/app/gallery/GalleryActivity;",
    "Lcom/twitter/explore/immersivemediaplayer/ui/activity/ImmersiveMediaPlayerActivity;",
    "Lcom/twitter/android/av/AVMediaPlayerActivity;",
    "Lcom/twitter/android/broadcast/fullscreen/BroadcastFullscreenActivity;",
)

private fun Field.toSmaliRef(): String = "$definingClass->$name:$type"

private fun FieldReference.toSmaliRef(): String = "$definingClass->$name:$type"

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
            if-eqz p1, :x_swipe_done
            iget-object v0, p0, ${controlViewField.toSmaliRef()}
            iget-object v1, p0, ${seekBarField.toSmaliRef()}
            iget-object v2, p0, ${playerField.toSmaliRef()}
            invoke-static { v0, v1, v2 }, $EXTENSION_CLASS->bindPlayer(Landroid/view/View;Landroid/widget/SeekBar;Ljava/lang/Object;)V
            iget-wide v1, p1, ${positionField.toSmaliRef()}
            iget-wide v3, p1, ${durationField.toSmaliRef()}
            invoke-static { v0, v1, v2, v3, v4 }, $EXTENSION_CLASS->updateProgress(Landroid/view/View;JJ)V
            :x_swipe_done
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
                invoke-static { p0, p1 }, $EXTENSION_CLASS->onDispatchTouchEvent(Landroid/app/Activity;Landroid/view/MotionEvent;)I
                move-result v0
                if-eqz v0, :pass
                const/4 v1, 0x1
                if-ne v0, v1, :cancel_super
                return v1
                :cancel_super
                invoke-static { p1 }, $EXTENSION_CLASS->createCancelEvent(Landroid/view/MotionEvent;)Landroid/view/MotionEvent;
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
            invoke-static { p0, p1 }, $EXTENSION_CLASS->onDispatchTouchEvent(Landroid/app/Activity;Landroid/view/MotionEvent;)I
            move-result v0
            if-eqz v0, :pass
            const/4 v1, 0x1
            if-ne v0, v1, :cancel_super
            return v1
            :cancel_super
            invoke-static { p1 }, $EXTENSION_CLASS->createCancelEvent(Landroid/view/MotionEvent;)Landroid/view/MotionEvent;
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

val videoSwipeGesturePatch = patch(
    name = "Video swipe to seek",
    description = "Keeps native horizontal swipe in the top 1/3 of X video players and turns horizontal swipe in the bottom 2/3 into seek-on-release with a floating HUD.",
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
    }
}
