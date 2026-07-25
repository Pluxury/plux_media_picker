package plux.plux_media_picker

import androidx.core.content.FileProvider;

/**
 * Providing a custom `FileProvider` prevents manifest `<provider>` name collisions.
 *
 *
 * See https://developer.android.com/guide/topics/manifest/provider-element.html for details.
 */
class PluxMediaPickerFileProvider : FileProvider()
