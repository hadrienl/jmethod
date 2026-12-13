#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Globalization.h>
#include <winrt/Windows.Graphics.Imaging.h>
#include <winrt/Windows.Media.Ocr.h>
#include <winrt/Windows.Storage.h>
#include <winrt/Windows.Storage.Streams.h>

#include <filesystem>
#include <fstream>

int recognizeAssessment(const wchar_t* input, const wchar_t* output) {
    try {
        winrt::init_apartment();
        using namespace winrt::Windows;
        auto engine = Media::Ocr::OcrEngine::TryCreateFromLanguage(Globalization::Language(L"fr"));
        if (!engine) engine = Media::Ocr::OcrEngine::TryCreateFromUserProfileLanguages();
        if (!engine) return 2;

        const auto file = Storage::StorageFile::GetFileFromPathAsync(input).get();
        const auto stream = file.OpenAsync(Storage::FileAccessMode::Read).get();
        const auto decoder = Graphics::Imaging::BitmapDecoder::CreateAsync(stream).get();
        const auto maximum = Media::Ocr::OcrEngine::MaxImageDimension();
        const auto width = decoder.PixelWidth();
        const auto height = decoder.PixelHeight();
        if (!width || !height || width > maximum || height > maximum) return 3;
        const auto bitmap = decoder.GetSoftwareBitmapAsync(
            Graphics::Imaging::BitmapPixelFormat::Bgra8,
            Graphics::Imaging::BitmapAlphaMode::Ignore
        ).get();
        std::ofstream text{std::filesystem::path(output), std::ios::binary};
        for (const auto& line : engine.RecognizeAsync(bitmap).get().Lines()) {
            text << winrt::to_string(line.Text()) << '\n';
        }
        return text.flush() ? 0 : 4;
    } catch (const winrt::hresult_error&) {
        return 2;
    }
}
