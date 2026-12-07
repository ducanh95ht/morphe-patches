/*
 * Copyright 2026 ducanh95ht.
 * Based on Morphe Patches (https://github.com/MorpheApp/morphe-patches).
 *
 * See the included NOTICE file for GPLv3 Section 7 terms.
 */

package app.morphe.patches.twitter.video.swipegesture

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.Opcode

internal const val VIDEO_CONTROL_VIEW_TYPE =
    "Lcom/twitter/media/av/ui/control/VideoControlView;"

internal const val IMMERSIVE_SCRUBBER_VIEW_TYPE =
    "Lcom/twitter/explore/immersive/ImmersiveVideoScrubberControlView;"

internal const val SEEKBAR_CHANGE_LISTENER_TYPE =
    "Landroid/widget/SeekBar\$OnSeekBarChangeListener;"

/**
 * Matches the progress update method on X's standard VideoControlView scrubber controller
 * (used in GalleryActivity, AVMediaPlayerActivity, and BroadcastFullscreenActivity).
 */
internal object StandardVideoProgressUpdateFingerprint : Fingerprint(
    returnType = "V",
    interfaces = listOf(SEEKBAR_CHANGE_LISTENER_TYPE),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J"),
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J", location = MatchAfterImmediately()),
        literal(1000L),
        methodCall(
            definingClass = "Landroid/widget/ProgressBar;",
            name = "setProgress",
            parameters = listOf("I")
        ),
    ),
    custom = { method, classDef ->
        method.parameterTypes.size == 1 &&
            classDef.fields.any { it.type == VIDEO_CONTROL_VIEW_TYPE }
    }
)

/**
 * Matches the progress update method on X's ImmersiveVideoScrubberControlView controller
 * (used in ImmersiveMediaPlayerActivity).
 */
internal object ImmersiveVideoProgressUpdateFingerprint : Fingerprint(
    returnType = "V",
    interfaces = listOf(SEEKBAR_CHANGE_LISTENER_TYPE),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J"),
        fieldAccess(opcode = Opcode.IGET_WIDE, type = "J", location = MatchAfterImmediately()),
        literal(1000L),
        methodCall(
            definingClass = "Landroid/widget/ProgressBar;",
            name = "setProgress",
            parameters = listOf("I")
        ),
    ),
    custom = { method, classDef ->
        method.parameterTypes.size == 1 &&
            classDef.fields.any { it.type == IMMERSIVE_SCRUBBER_VIEW_TYPE }
    }
)

