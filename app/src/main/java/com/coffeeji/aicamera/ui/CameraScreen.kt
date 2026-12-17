package com.coffeeji.aicamera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coffeeji.aicamera.CameraViewModel
import com.coffeeji.aicamera.R
import com.coffeeji.aicamera.pipeline.CameraStage
import com.coffeeji.aicamera.state.DetectedFace
import com.coffeeji.aicamera.state.PipelineStats
import kotlinx.coroutines.flow.StateFlow

private val BG = Color(0xFF0A0E14)
private val NEON = Color(0xFF00E5FF)
private val SUB = Color(0xFF9CA3AF)
private val GLASS = Color(0xFF111827).copy(alpha = 0.55f)

@Composable
fun CameraScreen(
    viewModel: CameraViewModel,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    overlayGranted: Boolean,
    onRequestOverlayPermission: () -> Unit,
    onClose: () -> Unit,
    onOpenVirtualmanDebug: () -> Unit
) {
    val loading by viewModel.loading.collectAsState()
    val recognitionLog by viewModel.recognitionLog.collectAsState()
    val cameraState by viewModel.cameraState.collectAsState()

    LaunchedEffect(hasPermission) {
        viewModel.onPermissionChanged(hasPermission)
    }

    Box(modifier = Modifier.fillMaxSize().background(BG)) {
        if (!hasPermission) {
            PermissionGate(onRequestPermission)
        } else {
            // 摄像头由前台服务独占，页面只绘制服务推送的帧；
            // 服务侧绑定失败时给出重试入口，避免两个 CameraX 绑定互相抢占相机。
            if (cameraState.stage == CameraStage.FAILED) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(GLASS)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "摄像头未连接",
                            color = NEON,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(cameraState.message.take(160), color = SUB, fontSize = 12.sp)
                        Spacer(Modifier.height(16.dp))
                        Button(
                            onClick = viewModel::retryCamera,
                            colors = ButtonDefaults.buttonColors(containerColor = NEON)
                        ) {
                            Text("重试连接", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            FaceOverlayCanvas(
                frameFlow = viewModel.frame,
                detectionsFlow = viewModel.detections,
                modifier = Modifier.fillMaxSize()
            )
            TopStatusBar(
                modifier = Modifier.align(Alignment.TopCenter),
                statsFlow = viewModel.stats
            )
            // 左上角识别结果滚动日志，置于顶部状态栏下方
            RecognitionLogPanel(
                records = recognitionLog,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 12.dp, top = 76.dp)
            )
            BottomPanel(
                modifier = Modifier.align(Alignment.BottomCenter),
                detectionsFlow = viewModel.detections
            )
        }

        // 右上角操作区：关闭页面 + 悬浮窗授权引导，与左上角识别日志分列两侧。
        // 挂在顶层 Box，不依赖摄像头权限，未授权或未加载完成时也能关闭页面。
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 12.dp, top = 76.dp)
                .widthIn(max = 150.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onClose,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GLASS,
                    contentColor = NEON
                )
            ) {
                Text(
                    stringResource(R.string.close_page),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Button(
                onClick = onOpenVirtualmanDebug,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = GLASS,
                    contentColor = NEON
                )
            ) {
                Text(
                    stringResource(R.string.open_virtualman_debug),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                stringResource(R.string.ai_generated_label),
                color = SUB,
                fontSize = 10.sp
            )

            if (!overlayGranted) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(GLASS)
                        .padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "悬浮窗未开启",
                        color = NEON,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        stringResource(R.string.overlay_guide_hint),
                        color = SUB,
                        fontSize = 10.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = onRequestOverlayPermission,
                        colors = ButtonDefaults.buttonColors(containerColor = NEON)
                    ) {
                        Text(
                            stringResource(R.string.overlay_guide_action),
                            color = Color.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 加载弹窗仅在已授权时显示，避免遮挡权限申请按钮
        if (hasPermission && loading.visible) {
            LoadingDialog(
                state = loading,
                onDismiss = viewModel::dismissLoading,
                onClose = onClose
            )
        }
    }
}

@Composable
private fun TopStatusBar(
    modifier: Modifier = Modifier,
    statsFlow: StateFlow<PipelineStats>
) {
    val stats by statsFlow.collectAsState()
    Row(
        modifier = modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(14.dp)).background(GLASS).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text("AI CAMERA", color = NEON, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = 2.sp)
        if (!stats.modelReady) {
            Text("模型缺失", color = Color(0xFFFF5252), fontSize = 13.sp)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${stats.fps} FPS", color = SUB, fontSize = 13.sp)
                Spacer(Modifier.width(12.dp))
                Text(stats.backend, color = NEON, fontSize = 13.sp)
                Spacer(Modifier.width(12.dp))
                Text("人脸 ${stats.faceCount}", color = SUB, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun BottomPanel(
    modifier: Modifier = Modifier,
    detectionsFlow: StateFlow<List<DetectedFace>>
) {
    val detections by detectionsFlow.collectAsState()
    val males = detections.count { it.attribute?.gender == "Male" }
    val females = detections.count { it.attribute?.gender == "Female" }

    Box(
        modifier = modifier.fillMaxWidth().padding(12.dp)
            .clip(RoundedCornerShape(16.dp)).background(GLASS).padding(16.dp)
    ) {
        Column {
            Text("实时统计", color = NEON, fontWeight = FontWeight.Bold, fontSize = 14.sp, letterSpacing = 1.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.SpaceEvenly, modifier = Modifier.fillMaxWidth()) {
                Stat("人数", detections.size.toString())
                Stat("♂", males.toString())
                Stat("♀", females.toString())
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        Text(label, color = SUB, fontSize = 12.sp)
    }
}

@Composable
private fun PermissionGate(onRequestPermission: () -> Unit) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(GLASS).padding(28.dp)
        ) {
            Text("需要摄像头权限", color = NEON, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Spacer(Modifier.height(10.dp))
            Text("本应用通过 USB 摄像头在本地离线\n分析人物属性，不会上传任何数据。", color = SUB, fontSize = 13.sp)
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(containerColor = NEON)
            ) {
                Text("授权并开启", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
    }
}
