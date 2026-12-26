package io.legado.app.ui.config.themeConfig

import android.content.ComponentName
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.legado.app.R
import io.legado.app.ui.main.Launcher0
import io.legado.app.ui.main.LauncherW
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.modalBottomSheet.AppModalBottomSheet
import io.legado.app.ui.widget.components.text.AppText
import io.legado.app.utils.getCompatDrawable
import splitties.init.appCtx

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LauncherIconPickerSheet(
    show: Boolean,
    selectedValue: String,
    onDismissRequest: () -> Unit,
    onValueChange: (String) -> Unit
) {
    val context = LocalContext.current
    val icons = LauncherIcons.list
    val currentValue = LauncherIcons.canonical(selectedValue)

    AppModalBottomSheet(
        show = show,
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.change_icon)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp)
        ) {

            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(icons, key = { it.value }) { item ->

                    val isSelected = item.value == currentValue
                    val drawable = remember(item.resId) {
                        context.getCompatDrawable(item.resId)
                    }

                    Box(
                        modifier = Modifier
                            .aspectRatio(1f)
                            .clip(MaterialTheme.shapes.large)
                            .background(
                                if (isSelected)
                                    LegadoTheme.colorScheme.secondaryContainer
                                else
                                    LegadoTheme.colorScheme.surfaceContainer
                            )
                            .then(
                                if (isSelected) {
                                    Modifier.border(
                                        width = 2.dp,
                                        color = LegadoTheme.colorScheme.primary,
                                        shape = MaterialTheme.shapes.large
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .clickable {
                                onValueChange(item.value)
                                onDismissRequest()
                            }
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AndroidView(
                            factory = { ctx ->
                                ImageView(ctx).apply {
                                    scaleType = ImageView.ScaleType.FIT_CENTER
                                }
                            },
                            update = { imageView ->
                                imageView.setImageDrawable(drawable)
                            },
                            modifier = Modifier.size(48.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

data class LauncherIconItem(
    val value: String,
    val label: String,
    val resId: Int,
    val component: ComponentName
)

object LauncherIcons {

    /** 只保留两套图标，第一项为默认。 */
    val list = listOf(
        LauncherIconItem(
            value = "ic_launcher",
            label = "iconMain",
            resId = R.mipmap.ic_launcher,
            component = ComponentName(appCtx, LauncherW::class.java)
        ),
        LauncherIconItem(
            value = "launcher0",
            label = "icon0",
            resId = R.mipmap.launcher0,
            component = ComponentName(appCtx, Launcher0::class.java)
        ),
    )

    /** 把旧版本遗留的图标值（launcher1..6 / launcherw 等）统一归到现行选项，默认第一项。 */
    fun canonical(value: String?): String =
        if (value?.trim()?.equals("launcher0", ignoreCase = true) == true) {
            "launcher0"
        } else {
            list.first().value
        }

    fun find(value: String?): LauncherIconItem? {
        val v = canonical(value)
        return list.firstOrNull { it.value == v }
    }
}
