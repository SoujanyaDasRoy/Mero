using Mero.Core.Data;
using Mero.Core.Music;
using NAudio.Wave;
using NAudio.Wave.SampleProviders;

namespace Mero.Core.Playback;

public enum PlayerStatus { Idle, Loading, Playing, Paused, Failed }

/// <summary>
/// Plays the queue through the Windows audio stack: audio is fetched whole into the cache (named by video id,
/// never a stored URL), decoded by Media Foundation, run through the equalizer and volume, and sent to WASAPI.
/// A song that cannot be fetched is a visible, retryable failure (spec §9), never a silent hang.
/// Events fire on whatever thread did the work; the UI marshals them.
/// </summary>
public sealed class PlayerEngine : IDisposable
{
    private readonly AudioCache _cache;
    private readonly PlayRecorder _recorder;
    private readonly object _gate = new();
    private CancellationTokenSource? _load;
    private (string SongId, CancellationTokenSource Cts)? _warm;
    private WasapiOut? _output;
    private MediaFoundationReader? _reader;
    private bool _stoppingOurselves;
    private float[] _eqGains = new float[10];
    private float _preampDb;
    private EqualizerSampleProvider? _eq;
    private VolumeSampleProvider? _volumeStage;
    private float _volume = 1f;
    private string _origin = "USER_CHOSE";

    public PlayerEngine(AudioCache cache, PlayRecorder recorder)
    {
        _cache = cache;
        _recorder = recorder;
    }

    public PlayQueue Queue { get; } = new();
    public PlayerStatus Status { get; private set; } = PlayerStatus.Idle;
    /// <summary>Why the current song failed, in words for the person; null otherwise.</summary>
    public string? Error { get; private set; }
    public Song? Current => Queue.Current;

    public event Action? StateChanged;

    /// <summary>Where a restored song starts when play is first pressed; also what the seek bar shows until then.</summary>
    private (string SongId, TimeSpan At)? _resume;

    /// <summary>The saved spot, but only while the restored song is still the current one.</summary>
    private TimeSpan? ResumeAt => _resume is { } r && r.SongId == Current?.Id ? r.At : null;

    public TimeSpan Position => _reader?.CurrentTime ?? ResumeAt ?? TimeSpan.Zero;
    public TimeSpan Duration => _reader?.TotalTime ?? TimeSpan.FromSeconds(Current?.DurationSec ?? 0);

    public float Volume
    {
        get => _volume;
        set
        {
            _volume = Math.Clamp(value, 0f, 1f);
            if (_volumeStage != null) _volumeStage.Volume = _volume;
        }
    }

    /// <summary>The ten band gains (dB) and preamp (dB); takes effect now and on every following song.</summary>
    public void SetEqualizer(IReadOnlyList<float> gainsDb, float preampDb)
    {
        _eqGains = [.. gainsDb];
        _preampDb = preampDb;
        _eq?.Configure(_eqGains, _preampDb);
    }

    /// <summary>Brings back last session's queue paused on the song, ready for play. Nothing is fetched until then.</summary>
    public void Restore(ResumeState state)
    {
        if (Queue.Current != null) return;
        Queue.Restore(state.Items, state.Index);
        _resume = (Queue.Current!.Id, TimeSpan.FromMilliseconds(state.PositionMs));
        SetStatus(PlayerStatus.Idle);
    }

    private void Raise() => StateChanged?.Invoke();

    /// <summary>Starts <paramref name="songs"/> at <paramref name="start"/>, keeping what was played behind it.</summary>
    public Task PlayAsync(IReadOnlyList<Song> songs, int start, string origin = "USER_CHOSE")
    {
        _origin = origin;
        Queue.Start(songs, start);
        return PlayCurrentAsync();
    }

    public async Task PlayCurrentAsync()
    {
        var song = Queue.Current;
        if (song == null)
        {
            StopOutput();
            SetStatus(PlayerStatus.Idle);
            return;
        }
        CancellationTokenSource cts;
        lock (_gate)
        {
            _load?.Cancel();
            _load = cts = new CancellationTokenSource();
            // Songs are fetched one at a time: a head start on some other song must not hold up the one just asked for.
            if (_warm is { } w && w.SongId != song.Id) { w.Cts.Cancel(); _warm = null; }
        }
        FinishRecording();
        StopOutput();
        Error = null;
        SetStatus(PlayerStatus.Loading);
        try
        {
            var path = await _cache.Get(song.Id, cts.Token);
            if (cts.IsCancellationRequested) return;
            Start(path);
            WarmNext();
        }
        catch (OperationCanceledException) { }
        catch (Exception e)
        {
            if (cts.IsCancellationRequested) return;
            Error = e is FileNotFoundException ? "That file isn't on this computer any more." : e is ExtractionFailed ? "Couldn't get this song from YouTube." : e is IOException or HttpRequestException ? "Couldn't download this song. Check your connection." : "This song couldn't be played.";
            SetStatus(PlayerStatus.Failed);
        }
    }

    [System.Diagnostics.CodeAnalysis.SuppressMessage("Usage", "CA1416")]
#pragma warning disable CS0618 // WasapiOut is the simple shared-mode output we want
    private void Start(string path)
    {
        var reader = new MediaFoundationReader(path);
        if (ResumeAt is { } at && at < reader.TotalTime - TimeSpan.FromSeconds(2)) reader.CurrentTime = at;
        _resume = null;
        var eq = new EqualizerSampleProvider(reader.ToSampleProvider());
        eq.Configure(_eqGains, _preampDb);
        var volume = new VolumeSampleProvider(eq) { Volume = _volume };
        var output = new WasapiOut();
        output.Init(volume);
        output.PlaybackStopped += OnStopped;
        lock (_gate)
        {
            _reader = reader;
            _eq = eq;
            _volumeStage = volume;
            _output = output;
        }
        output.Play();
        _recorder.OnPlaying(Queue.Current!, (long)reader.CurrentTime.TotalMilliseconds, _origin);
        SetStatus(PlayerStatus.Playing);
    }
#pragma warning restore CS0618

    private void OnStopped(object? sender, StoppedEventArgs e)
    {
        if (!ReferenceEquals(sender, _output) || _stoppingOurselves) return;
        if (e.Exception != null)
        {
            Error = "Playback stopped unexpectedly.";
            SetStatus(PlayerStatus.Failed);
            return;
        }
        // The song played to its end by itself.
        _ = AdvanceAsync(auto: true);
    }

    private async Task AdvanceAsync(bool auto)
    {
        FinishRecording();
        switch (Queue.Advance(auto))
        {
            case PlayQueue.Step.Moved:
                await PlayCurrentAsync();
                break;
            case PlayQueue.Step.Restart:
                StopOutput();
                await PlayCurrentAsync();
                break;
            default:
                StopOutput();
                SetStatus(PlayerStatus.Idle);
                break;
        }
    }

    public Task NextAsync() => AdvanceAsync(auto: false);

    public async Task PreviousAsync()
    {
        var position = (long)Position.TotalMilliseconds;
        if (Queue.Previous(position) == PlayQueue.Step.Restart && _reader != null) Seek(TimeSpan.Zero);
        else await PlayCurrentAsync();
    }

    public void Pause()
    {
        if (Status != PlayerStatus.Playing || _output == null) return;
        _recorder.OnPaused((long)Position.TotalMilliseconds);
        _output.Pause();
        SetStatus(PlayerStatus.Paused);
    }

    public void Resume()
    {
        if (Status != PlayerStatus.Paused || _output == null) return;
        _output.Play();
        _recorder.OnPlaying(Queue.Current!, (long)Position.TotalMilliseconds, _origin);
        SetStatus(PlayerStatus.Playing);
    }

    public void TogglePause()
    {
        if (Status == PlayerStatus.Playing) Pause();
        else if (Status == PlayerStatus.Paused) Resume();
        else if (Status is PlayerStatus.Failed or PlayerStatus.Idle) _ = PlayCurrentAsync();
    }

    public void Seek(TimeSpan to)
    {
        var reader = _reader;
        if (reader == null)
        {
            if (Status == PlayerStatus.Idle && Current != null) { _resume = (Current.Id, to); Raise(); } // seeking a restored song before it plays
            return;
        }
        var from = (long)reader.CurrentTime.TotalMilliseconds;
        to = TimeSpan.FromMilliseconds(Math.Clamp(to.TotalMilliseconds, 0, Math.Max(0, reader.TotalTime.TotalMilliseconds - 200)));
        reader.CurrentTime = to;
        _recorder.OnSeek(from, (long)to.TotalMilliseconds);
        Raise();
    }

    /// <summary>"Retry" after a failure: tries the same song again.</summary>
    public Task RetryAsync() => PlayCurrentAsync();

    private void WarmNext()
    {
        if (Queue.PeekNext() is not { } next || _cache.Has(next.Id)) return;
        var cts = new CancellationTokenSource();
        lock (_gate) _warm = (next.Id, cts);
        _ = _cache.Get(next.Id, cts.Token).ContinueWith(t => _ = t.Exception, TaskScheduler.Default); // best effort
    }

    private void FinishRecording()
    {
        if (_reader == null) return;
        _recorder.OnEnded((long)_reader.CurrentTime.TotalMilliseconds, (long)_reader.TotalTime.TotalMilliseconds);
    }

    private void StopOutput()
    {
        WasapiOut? output;
        MediaFoundationReader? reader;
        lock (_gate)
        {
            (output, reader) = (_output, _reader);
            (_output, _reader, _eq, _volumeStage) = (null, null, null, null);
        }
        if (output == null && reader == null) return;
        _stoppingOurselves = true;
        try { output?.Stop(); output?.Dispose(); reader?.Dispose(); }
        finally { _stoppingOurselves = false; }
    }

    private void SetStatus(PlayerStatus s)
    {
        Status = s;
        Raise();
    }

    public void Dispose()
    {
        _load?.Cancel();
        FinishRecording();
        StopOutput();
    }
}
