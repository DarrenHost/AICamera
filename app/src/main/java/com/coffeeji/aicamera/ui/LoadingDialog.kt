package com.coffeeji.aicamera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.coffeeji.aicamera.state.LoadPhase
import com.coffeeji.aicamera.state.LoadingState

private val Neon = Color(0xFF00E5FF)
private val Sub = Color(0xFF9CA3AF)
private val Pending = Color(0xFF6B7280)
private val Error = Color(0xFFFF5252)

private val STEPS = listOf(
    LoadPhase.MODELS,
    LoadPhase.DETECTOR,
    LoadPhase.CAMERA,
    LoadPhase.FIRST_FRAME,
    LoadPhase.RECOGNITION
)

/** 启动加载弹窗：展示总进度条、分步状态与当前说明，完成后由 ViewModel 自动关闭 */
@Composable
fun LoadingDialog(
    state: LoadingState,
    onDismiss: () -> Unit,
    onClose: () -> Unit = {}
) {
    val hasError = state.error != null
    Dialog(
        onDismissRequest = { if (hasError) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = hasError,
            dismissOnClickOutside = hasError
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color(0xFF111827))
                .padding(24.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "AI CAMERA",
                    color = Neon,
                    fontSize = 12.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onClose) {
                    Text("关闭页面", color = Sub, fontSize = 11.sp)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (hasError) "启动未完成" else "正在启动",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(state.detail, color = Sub, fontSize = 13.sp)

            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0x33FFFFFF))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(state.progress.coerceIn(0.001f, 1f))
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(Neon)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text(
                    "${state.percent}%",
                    color = Neon,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(22.dp))
            val current = state.phase.ordinal
            STEPS.forEachIndexed { index, phase ->
                val step = when {
                    state.phase == LoadPhase.DONE || index < current -> StepUi.DONE
                    index == current -> if (hasError) StepUi.FAILED else StepUi.RUNNING
                    else -> StepUi.PENDING
                }
                StepRow(phase.label, step)
                if (index != STEPS.lastIndex) Spacer(Modifier.height(14.dp))
            }

            if (hasError) {
                Spacer(Modifier.height(20.dp))
                Text(state.error.orEmpty(), color = Error, fontSize = 13.sp)
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Neon)
                ) {
                    Text("关闭", color = Color.Black, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private enum class StepUi { PENDING, RUNNING, DONE, FAILED }

@Composable
private fun StepRow(label: String, state: StepUi) {
    val dot = when (state) {
        StepUi.DONE -> Neon
        StepUi.RUNNING -> Neon
        StepUi.FAILED -> Error
        StepUi.PENDING -> Pending
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            color = if (state == StepUi.PENDING) Pending else Color.White,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        when (state) {
            StepUi.RUNNING -> CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = Neon
            )
            StepUi.DONE -> Text("完成", color = Neon, fontSize = 11.sp)
            StepUi.FAILED -> Text("未就绪", color = Error, fontSize = 11.sp)
            StepUi.PENDING -> Text("等待", color = Pending, fontSize = 11.sp)
        }
    }
}
