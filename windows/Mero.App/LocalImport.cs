using Mero.Core.Data;
using Windows.Storage;
using Windows.Storage.Pickers;
using WinRT.Interop;

namespace Mero.App;

/// <summary>"On this PC": adds audio files from the computer, titled from their own tags (Windows reads them), played where they are.</summary>
public static class LocalImport
{
    /// <summary>Adds the files; returns the songs made. Unreadable ones are skipped.</summary>
    public static async Task<List<Song>> AddFiles(IEnumerable<string> paths)
    {
        var added = new List<Song>();
        foreach (var path in paths.Where(LocalSongs.IsAudioFile))
        {
            try
            {
                var props = await (await StorageFile.GetFileFromPathAsync(path)).Properties.GetMusicPropertiesAsync();
                var title = string.IsNullOrWhiteSpace(props.Title) ? Path.GetFileNameWithoutExtension(path) : props.Title.Trim();
                added.Add(Services.Library.AddLocal(path, title, props.Artist?.Trim() ?? "", props.Album?.Trim() ?? "", (int)props.Duration.TotalSeconds));
            }
            catch (Exception e) when (e is IOException or UnauthorizedAccessException or System.Runtime.InteropServices.COMException or ArgumentException) { }
        }
        if (added.Count > 0) Services.NotifyLibraryChanged();
        return added;
    }

    public static async Task<List<Song>> PickFiles()
    {
        var picker = new FileOpenPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(MainWindow.Main));
        foreach (var ext in LocalSongs.Extensions) picker.FileTypeFilter.Add(ext);
        var files = await picker.PickMultipleFilesAsync();
        return files == null ? [] : await AddFiles(files.Select(f => f.Path));
    }

    public static async Task<List<Song>> PickFolder()
    {
        var picker = new FolderPicker();
        InitializeWithWindow.Initialize(picker, WindowNative.GetWindowHandle(MainWindow.Main));
        picker.FileTypeFilter.Add("*");
        var folder = await picker.PickSingleFolderAsync();
        return folder == null ? [] : await AddFiles(await Task.Run(() => LocalSongs.AudioFilesIn(folder.Path)));
    }
}
