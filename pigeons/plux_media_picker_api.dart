import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: './lib/src/messages.g.dart',
    swiftOut: './ios/plux_media_picker/Sources/plux_media_picker/messages.g.swift',
    kotlinOut: './android/src/main/kotlin/plux/plux_media_picker/Messages.g.kt',
    // Without an explicit package the generated types land in the Kotlin root package, where they
    // collide with the output of any other pigeon plugin in the same app.
    kotlinOptions: KotlinOptions(package: 'plux.plux_media_picker'),
    dartPackageName: 'plux_media_picker',
  ),
)
enum PluxMediaPickerResultCode {
  success,
  loadFileFailed,
  invalidImageData,
  compressionFailed,
  saveFailed,
  invalidFile,
  permissionAccessDenied,
  mediaTypeGetFailed,
}

/// What kind of content a file holds. Doubles as the filter for the pickers.
enum PluxMediaType { image, video, file }

/// Which picker produced a file. Lets a result recovered by `getLostFiles` be handed back to the
/// call it belongs to instead of to whichever picker happens to run first.
enum PluxMediaSource { camera, gallery, files }

class PluxMediaPickerResult {
  final List<PluxFile> pluxFiles;
  final PluxMediaPickerResultCode code;
  final String? errorMessage;

  PluxMediaPickerResult(this.pluxFiles, this.code, this.errorMessage);
}

class PluxFile {
  /// Opaque handle to the content. Only the plugin knows what it points at - a content uri on
  /// Android, a security scoped bookmark on iOS - and it is what [readFileStream] and
  /// [copyToFile] expect.
  final String uri;

  /// Absolute path, set only when a real file exists that `dart:io` may open.
  final String? path;

  final String name;

  /// Size in bytes, null when the source does not report one.
  final int? size;

  final String mimeType;
  final PluxMediaType type;
  final PluxMediaSource source;

  PluxFile(this.uri, this.path, this.name, this.size, this.mimeType, this.type, this.source);
}

class FileEventData {
  final Uint8List data;

  FileEventData(this.data);
}

@HostApi()
abstract class PluxMediaPickerApi {
  @async
  PluxMediaPickerResult pickCamera({PluxMediaType mediaType = PluxMediaType.image, double quality = 0.8});

  @async
  PluxMediaPickerResult pickGallery({
    int maxLimit = 10,
    double quality = 0.8,
    PluxMediaType? mediaType,
    bool asFile = false,
  });

  @async
  PluxMediaPickerResult pickFiles({List<String> allowedExtensions = const [], int maxLimit = 1});

  /// Copies the content behind [uri] to [destinationPath] without the bytes ever crossing into
  /// Dart, and reports the resulting file as coming from [source].
  @async
  PluxMediaPickerResult copyToFile(String uri, String destinationPath, PluxMediaSource source);

  String? readFileStream(String uri, String sessionId, int bufferSize);

  PluxMediaPickerResult getLostFiles();

  bool clearCache();
}

@EventChannelApi()
abstract class PluxEventChannelApi {
  FileEventData fileStreamEvents();
}
