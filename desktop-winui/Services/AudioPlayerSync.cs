using System;
using System.Buffers.Binary;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Threading;
using System.Threading.Tasks;
using LibVLCSharp.Shared;
using VoidPlayer.WinUI.Models;
using VoidPlayer.WinUI.Services.Sync;

namespace VoidPlayer.WinUI.Services;

/// <summary>Listen Together side of the player. The user's own queue stays untouched while following a host.</summary>
public partial class AudioPlayerService : ISyncPlayer
{
    private sealed record TimeReport(long PositionMs, long AtNanos);

    private volatile TimeReport _time = new(0, 0);
    private bool _following;
    private float _followedRate = 1f;
    private float _syncRateNudge = 1f;
    private SongItem? _resumeSong;
    private TimeSpan _resumePosition;
    private CancellationTokenSource? _scheduledStart;

    public bool IsFollowing => _following;

    /// <summary>The song and position to come back to, never the host's.</summary>
    public string? ResumeSongId => (_following ? _resumeSong : CurrentSong)?.Id;
    public TimeSpan ResumePosition => _following ? _resumePosition : CurrentPosition;

    // libVLC reports the time only every 250 ms or so, so fill in what has passed since.
    public long LivePositionMs
    {
        get
        {
            var time = _time;
            if (!IsPlaying) return time.PositionMs;
            double elapsedMs = Math.Clamp((SyncClock.NowNanos - time.AtNanos) / 1e6, 0, 1_000);
            return time.PositionMs + (long)(elapsedMs * EffectiveRate);
        }
    }

    private float EffectiveRate
    {
        get
        {
            double product = (_following ? _followedRate : PlaybackRate) * _syncRateNudge;
            return double.IsFinite(product) ? (float)Math.Clamp(product, 0.25, 2.0) : 1.0f;
        }
    }

    private void SetTimeBase(long positionMs) => _time = new TimeReport(positionMs, SyncClock.NowNanos);

    private void ApplyRate()
    {
        SetTimeBase(LivePositionMs);
        _mediaPlayer.SetRate(EffectiveRate);
    }

    public Task<T> RunAsync<T>(Func<T> action)
    {
        var result = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        bool queued = _dispatcherQueue?.TryEnqueue(() =>
        {
            try { result.SetResult(action()); }
            catch (Exception ex) { result.SetException(ex); }
        }) == true;
        if (!queued) result.SetException(new InvalidOperationException("The player is closed"));
        return result.Task;
    }

    public SyncSnapshot Snapshot(int maxUpcoming)
    {
        var songs = CurrentSong == null ? [] : Queue.Skip(CurrentIndex + 1).Take(maxUpcoming - 1).Prepend(CurrentSong);
        var tracks = songs.Select(s => new SyncTrack(TrackId(s.Id), s.Title, s.Artist, s.Album, (long)s.Duration.TotalMilliseconds, s.FilePath)).ToList();
        return new SyncSnapshot(tracks, IsPlaying, LivePositionMs, EffectiveRate, SyncClock.NowNanos);
    }

    private static long TrackId(string songId) =>
        BinaryPrimitives.ReadInt64BigEndian(SHA256.HashData(Encoding.UTF8.GetBytes(songId))) & long.MaxValue;

    public void BeginFollowing()
    {
        _resumeSong = CurrentSong;
        _resumePosition = CurrentPosition;
        _restorePending = false;
        if (IsPlaying) _mediaPlayer.SetPause(true);
        IsPlaying = false;
        _following = true;
    }

    public void PlayScheduled(SyncTrack track, long startAtNanos, long positionMs, float rate)
    {
        _scheduledStart?.Cancel();
        _scheduledStart?.Dispose();
        _scheduledStart = null;
        StopCurrentMedia();
        IsPlaying = false;
        _followedRate = float.IsFinite(rate) ? Math.Clamp(rate, 0.25f, 2.0f) : 1.0f;
        _syncRateNudge = 1f;
        var song = new SongItem
        {
            Id = $"sync-{track.TrackId}",
            Title = track.Title,
            Artist = track.Artist,
            Album = track.Album,
            Duration = TimeSpan.FromMilliseconds(track.DurationMs),
            FilePath = track.FilePath
        };
        CurrentSong = song;
        TotalDuration = song.Duration;
        CurrentPosition = TimeSpan.FromMilliseconds(positionMs);
        _scheduledStart = new CancellationTokenSource();
        _ = StartFollowedAsync(song, startAtNanos, positionMs, _scheduledStart.Token);
    }

    private async Task StartFollowedAsync(SongItem song, long startAtNanos, long positionMs, CancellationToken token)
    {
        try
        {
            var wait = TimeSpan.FromMilliseconds((startAtNanos - SyncClock.NowNanos) / 1e6);
            if (wait > TimeSpan.Zero) await Task.Delay(wait, token);
            token.ThrowIfCancellationRequested();
            _currentMedia = new Media(_libVlc, song.FilePath, FromType.FromPath);
            _currentMedia.AddOption(FormattableString.Invariant($":start-time={positionMs / 1000.0:0.000}"));
            if (IsNormalizationEnabled) _currentMedia.AddOption(":audio-filter=compressor");
            IsPlaying = _mediaPlayer.Play(_currentMedia);
            SetTimeBase(positionMs);
            _mediaPlayer.SetRate(EffectiveRate);
            ApplyPlayerVolume();
            ApplyEqualizer();
            PlaybackError = IsPlaying ? null : $"Could not play: {song.Title}";
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            App.WriteCrashLog($"AudioPlayerService.StartFollowedAsync failed: {ex.Message}");
        }
    }

    public void PauseFollowing()
    {
        _scheduledStart?.Cancel();
        _scheduledStart?.Dispose();
        _scheduledStart = null;
        SetTimeBase(LivePositionMs);
        if (IsPlaying) _mediaPlayer.SetPause(true);
        IsPlaying = false;
    }

    public void SeekFollowing(long positionMs)
    {
        if (_mediaPlayer.State == VLCState.Ended && CurrentSong is { } song)
        {
            // VLC cannot seek a song that has ended, and the host may repeat it.
            if (positionMs >= song.Duration.TotalMilliseconds) return;
            StopCurrentMedia();
            _ = StartFollowedAsync(song, 0, positionMs, _scheduledStart?.Token ?? default);
            return;
        }
        _mediaPlayer.Time = positionMs;
        SetTimeBase(positionMs);
    }

    public void SetRateNudge(float factor)
    {
        float nudge = float.IsFinite(factor) ? Math.Clamp(factor, 0.98f, 1.02f) : 1.0f;
        if (nudge == _syncRateNudge) return;
        _syncRateNudge = nudge;
        ApplyRate();
    }

    public void StopFollowing()
    {
        if (!_following) return;
        EndFollowMode();
        StopCurrentMedia();
        IsPlaying = false;
        CurrentPosition = _resumePosition; // Before the song: a song change saves both.
        CurrentSong = _resumeSong;
        TotalDuration = _resumeSong?.Duration ?? TimeSpan.Zero;
        SetTimeBase((long)_resumePosition.TotalMilliseconds);
        _restorePending = _resumeSong != null;
    }

    private void EndFollowMode()
    {
        if (!_following) return;
        _following = false;
        _scheduledStart?.Cancel();
        _syncRateNudge = 1f;
    }
}
