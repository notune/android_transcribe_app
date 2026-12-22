package dev.notune.transcribe

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import dev.notune.transcribe.ui.AppIcon
import dev.notune.transcribe.ui.AppTheme

/** A made-up chat and a made-up video, for the screenshots in the app stores. Only in debug builds. */
class SceneActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(state)
        val lines = intent.getStringArrayExtra("chat")
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    if (lines != null) Chat(lines.toList(), intent.getStringExtra("hint").orEmpty()) else Video(intent.getStringExtra("title").orEmpty())
                }
            }
        }
    }
}

@Composable
private fun Chat(lines: List<String>, hint: String) = Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
    Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Text("M", color = MaterialTheme.colorScheme.onTertiaryContainer, style = MaterialTheme.typography.titleLarge)
        }
        Text("Mia", style = MaterialTheme.typography.titleLarge)
    }
    Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        lines.forEachIndexed { i, line ->
            val mine = i % 2 == 1
            Surface(
                Modifier.widthIn(max = 290.dp).align(if (mine) Alignment.End else Alignment.Start),
                shape = RoundedCornerShape(20.dp),
                color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
            ) { Text(line, Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyLarge) }
        }
    }
    var text by remember { mutableStateOf(TextFieldValue()) }
    OutlinedTextField(
        text, { text = it }, Modifier.fillMaxWidth().padding(20.dp), placeholder = { Text(hint) }, shape = RoundedCornerShape(28.dp),
        trailingIcon = { AppIcon(R.drawable.ic_mic, tint = MaterialTheme.colorScheme.primary) },
    )
}

@Composable
private fun Video(title: String) = Column(Modifier.fillMaxSize().safeDrawingPadding()) {
    Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
        Canvas(Modifier.fillMaxSize()) {
            val (w, h) = size
            drawRect(Brush.verticalGradient(listOf(Color(0xFF274B6D), Color(0xFFE9A178), Color(0xFFF7D9A8))))
            drawCircle(Color(0xFFFFF1CF), h * 0.09f, Offset(w * 0.68f, h * 0.5f))
            fun hills(color: Color, vararg points: Pair<Float, Float>) = drawPath(
                Path().apply {
                    moveTo(0f, h)
                    lineTo(0f, points[0].second * h)
                    for (i in 1 until points.size) {
                        val (x0, y0) = points[i - 1]
                        val (x1, y1) = points[i]
                        cubicTo((x0 + x1) / 2 * w, y0 * h, (x0 + x1) / 2 * w, y1 * h, x1 * w, y1 * h)
                    }
                    lineTo(w, h)
                    close()
                },
                color,
            )
            hills(Color(0xFF8C6F86), 0f to 0.55f, 0.22f to 0.38f, 0.45f to 0.6f, 0.75f to 0.42f, 1f to 0.58f)
            hills(Color(0xFF4E5B7A), 0f to 0.7f, 0.3f to 0.58f, 0.6f to 0.76f, 1f to 0.6f)
            hills(Color(0xFF1F3A4A), 0f to 0.8f, 0.35f to 0.88f, 0.7f to 0.76f, 1f to 0.9f)
            drawRect(Color.White.copy(alpha = 0.35f), Offset(0f, h - 4.dp.toPx()), size.copy(height = 4.dp.toPx()))
            drawRect(Color(0xFF82D5C8), Offset(0f, h - 4.dp.toPx()), size.copy(width = w * 0.3f, height = 4.dp.toPx()))
        }
    }
    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        for (width in listOf(0.5f, 0.85f, 0.7f)) {
            Spacer(Modifier.fillMaxWidth(width).height(12.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape))
        }
        for (i in 0..2) {
            Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Spacer(Modifier.size(136.dp, 76.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(12.dp)))
                Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Spacer(Modifier.fillMaxWidth(0.9f).height(12.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape))
                    Spacer(Modifier.fillMaxWidth(0.6f).height(12.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape))
                }
            }
        }
    }
}
