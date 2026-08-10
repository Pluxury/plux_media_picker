#
# To learn more about a Podspec see http://guides.cocoapods.org/syntax/podspec.html.
# Run `pod lib lint plux_media_picker.podspec` to validate before publishing.
#
Pod::Spec.new do |s|
  s.name             = 'plux_media_picker'
  s.version          = '2.0.0'
  s.summary          = 'Pick photos, videos and files with the native iOS pickers.'
  s.description      = <<-DESC
A Flutter plugin that provides a unified API to pick photos, videos, and files from the
device's gallery, camera, and file system, and to read the result as a stream.
                       DESC
  s.homepage         = 'https://github.com/Pluxury/plux_media_picker'
  s.license          = { :file => '../LICENSE' }
  s.author           = { 'Pluxury' => 'https://github.com/Pluxury' }
  s.source           = { :path => '.' }
  s.source_files = 'plux_media_picker/Sources/plux_media_picker/**/*'
  s.dependency 'Flutter'
  # PHPickerViewController, UTType and UIDocumentPickerViewController(forOpeningContentTypes:)
  # are all iOS 14+, and the sources carry no availability guards; Package.swift asks for 15.0.
  s.platform = :ios, '15.0'

  # Flutter.framework does not contain a i386 slice.
  s.pod_target_xcconfig = { 'DEFINES_MODULE' => 'YES', 'EXCLUDED_ARCHS[sdk=iphonesimulator*]' => 'i386' }
  s.swift_version = '5.0'
end
