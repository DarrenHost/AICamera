package com.coffeeji.aicamera.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.coffeeji.aicamera.state.RecognitionRecord

private val Neon = Color(0xFF00E5FF)
private val Sub = Color(0xFF9CA3AF)
private val Glass = Color(0xFF111827).copy(alpha = 0.72f)

/**
 * 左上角识别结果滚动面板。
 * 每条记录以「中文主行 + 英文副行」双语展示，新记录到达时自动滚动到底部。
 */
@Composable
fun RecognitionLogPanel(
    records: List<RecognitionRecord>,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(records.size) {
        if (records.isNotEmpty()) listState.animateScrollToItem(records.lastIndex)
    }

    Column(
        modifier = modifier
            .width(280.dp)
            .heightIn(max = 210.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Glass)
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "识别结果",
                color = Neon,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text("RECOGNITION LOG", color = Sub, fontSize = 10.sp, letterSpacing = 1.sp)
        }
        Spacer(Modifier.height(8.dp))

        if (records.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxWidth().height(48.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Column {
                    Text("等待识别结果…", color = Color.White, fontSize = 12.sp)
                    Text("Waiting for detection…", color = Sub, fontSize = 10.sp)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(records, key = { it.id }) { record ->
                    LogRow(record)
                }
            }
        }
    }
}

@Composable
private fun LogRow(record: RecognitionRecord) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0x2200E5FF))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("#${record.id}  ${record.time}", color = Sub, fontSize = 10.sp)
            Text(
                "${record.faceCount} 人 / ${(record.confidence * 100).toInt()}%",
                color = Neon,
                fontSize = 10.sp
            )
        }
        Spacer(Modifier.height(3.dp))
        Text(record.zh, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(2.dp))
        Text(record.en, color = Sub, fontSize = 10.sp)
    }
}
