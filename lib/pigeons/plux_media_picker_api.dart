import 'package:pigeon/pigeon.dart';

@ConfigurePigeon(
  PigeonOptions(
    dartOut: '././lib/src/messages.g.dart',
    swiftOut: '././ios/plux_media_picker/Sources/plux_media_picker/messages.g.swift',
    kotlinOut: '././android/src/main/kotlin/plux/plux_media_picker/Messages.g.kt',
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
  final List<String> paths;
  final PluxMediaPickerResultCode code;
  final String? errorMessage;

  PluxMediaPickerResult(this.paths, this.code, this.errorMessage);
}

@HostApi()
abstract class PluxMediaPickerApi {
  @async
  PluxMediaPickerResult pickCamera({CameraMediaType mediaType = CameraMediaType.image, double quality = 0.8});

  @async
  PluxMediaPickerResult pickGallery({int maxLimit = 10, double quality = 0.8});

  @async
  PluxMediaPickerResult pickFile({bool multipleSelection = false, List<String> allowedExtensions = const []});

  PluxMediaPickerResult getLostFiles();

  bool clearCache();
}
