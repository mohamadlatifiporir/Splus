package ir.latifipor.raspberrypy

import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation

internal object PyGoUiEnhancements {
    val fontFamily: FontFamily by lazy {
        FontFamily(
            Font(R.font.vazirmatn_regular, FontWeight.Normal),
            Font(R.font.vazirmatn_medium, FontWeight.Medium),
            Font(R.font.vazirmatn_bold, FontWeight.Bold)
        )
    }

    val typography: Typography by lazy {
        val base = Typography()
        fun androidx.compose.ui.text.TextStyle.withPyGoFont() = copy(fontFamily = fontFamily)
        base.copy(
            displayLarge = base.displayLarge.withPyGoFont(),
            displayMedium = base.displayMedium.withPyGoFont(),
            displaySmall = base.displaySmall.withPyGoFont(),
            headlineLarge = base.headlineLarge.withPyGoFont(),
            headlineMedium = base.headlineMedium.withPyGoFont(),
            headlineSmall = base.headlineSmall.withPyGoFont(),
            titleLarge = base.titleLarge.withPyGoFont(),
            titleMedium = base.titleMedium.withPyGoFont(),
            titleSmall = base.titleSmall.withPyGoFont(),
            bodyLarge = base.bodyLarge.withPyGoFont(),
            bodyMedium = base.bodyMedium.withPyGoFont(),
            bodySmall = base.bodySmall.withPyGoFont(),
            labelLarge = base.labelLarge.withPyGoFont(),
            labelMedium = base.labelMedium.withPyGoFont(),
            labelSmall = base.labelSmall.withPyGoFont()
        )
    }
}

internal class PythonSyntaxTransformation : VisualTransformation {
    private val tokens = Regex(
        "(?m)#.*$|'''[\\s\\S]*?'''|\\\"\\\"\\\"[\\s\\S]*?\\\"\\\"\\\"|'(?:\\\\\\.|[^'\\\\])*'|\\\"(?:\\\\\\.|[^\\\"\\\\])*\\\"|@\\w+|\\b(?:False|None|True|and|as|assert|async|await|break|class|continue|def|del|elif|else|except|finally|for|from|global|if|import|in|is|lambda|nonlocal|not|or|pass|raise|return|try|while|with|yield)\\b|\\b(?:print|len|range|enumerate|zip|map|filter|sum|min|max|str|int|float|list|dict|set|tuple|open|super|self)\\b|\\b\\d+(?:\\.\\d+)?\\b"
    )

    override fun filter(text: AnnotatedString): TransformedText {
        val source = text.text
        val highlighted = buildAnnotatedString {
            append(source)
            tokens.findAll(source).forEach { match ->
                val token = match.value
                val color = when {
                    token.startsWith("#") -> Color(0xFF7F9B8B)
                    token.startsWith("'") || token.startsWith("\"") -> Color(0xFFA8D68D)
                    token.startsWith("@") -> Color(0xFFFFC66D)
                    token.firstOrNull()?.isDigit() == true -> Color(0xFFF78C6C)
                    token in setOf("print", "len", "range", "enumerate", "zip", "map", "filter", "sum", "min", "max", "str", "int", "float", "list", "dict", "set", "tuple", "open", "super", "self") -> Color(0xFF82AAFF)
                    else -> Color(0xFFC792EA)
                }
                addStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium), match.range.first, match.range.last + 1)
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}
