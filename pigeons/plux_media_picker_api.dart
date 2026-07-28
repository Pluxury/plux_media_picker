import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: './lib/src/messages.g.dart',
    swiftOut: './ios/plux_media_picker/Sources/plux_media_picker/messages.g.swift',
    kotlinOut: './android/src/main/kotlin/plux/plux_media_picker/Messages.g.kt',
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

enum CameraMediaType { any, image, video }

class PluxMediaPickerResult {
  final List<PluxFile> pluxFiles;
  final PluxMediaPickerResultCode code;
  final String? errorMessage;

  PluxMediaPickerResult(this.pluxFiles, this.code, this.errorMessage);
}

class PluxFile {
  /// The uri by which the file can be read on Android
  final String uri;
  final String path;
  final String name;
  final int size;

  PluxFile(this.uri, this.path, this.name, this.size);
}

class FileEventData {
  final Uint8List data;

  FileEventData(this.data);
}

@HostApi()
abstract class PluxMediaPickerApi {
  @async
  PluxMediaPickerResult pickCamera({CameraMediaType mediaType = CameraMediaType.image, double quality = 0.8});

  @async
  PluxMediaPickerResult pickGallery({int maxLimit = 10, double quality = 0.8});

  @async
  PluxMediaPickerResult pickFile({List<String> allowedExtensions = const []});

  String? readFileStream(String uri, String sessionId, int bufferSize);

  PluxMediaPickerResult getLostFiles();

  bool clearCache();
}

@EventChannelApi()
abstract class PluxEventChannelApi {
  FileEventData fileStreamEvents();
}
