using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Threading;
using System.Threading.Tasks;

namespace VoidPlayer.WinUI.Services.Sync;

public sealed record SyncTrack(long TrackId, string Title, string Artist, string Album, long DurationMs, string FilePath);

/// <summary>What the host plays. <paramref name="Upcoming"/> starts with the current song.</summary>
public sealed record SyncSnapshot(IReadOnlyList<SyncTrack> Upcoming, bool IsPlaying, long PositionMs, float Rate, long AtNanos);

/// <summary>The player as Listen Together needs it. Everything but <see cref="RunAsync"/> is called inside RunAsync.</summary>
public interface ISyncPlayer
{
    Task<T> RunAsync<T>(Func<T> action);
    SyncSnapshot Snapshot(int maxUpcoming);
    void BeginFollowing();
    /// <summary>False once the user plays something of their own.</summary>
    bool IsFollowing { get; }
    void PlayScheduled(SyncTrack track, long startAtNanos, long positionMs, float rate);
    void PauseFollowing();
    void SeekFollowing(long positionMs);
    void SetRateNudge(float factor);
    long LivePositionMs { get; }
    /// <summary>Puts the user's own song back, paused, unless they already play something else.</summary>
    void StopFollowing();
}

public enum SyncRole { Off, Host, Listener }

public sealed record JoinPrompt(string DeviceName, string Code, TaskCompletionSource<bool> Decision);

/// <summary>
/// Plays the same song at the same time on several devices in one network. Mirrors ListenTogetherManager.kt
/// and speaks the same protocol. <see cref="Changed"/> can come from any thread.
/// </summary>
public sealed class ListenTogether(
    ISyncPlayer player, Func<string, IEnumerable<string>> localFilesByTitle, string cacheDirectory,
    string appVersion, string deviceName, IPAddress? bindAddress = null) : IDisposable
{
    private const int MaxListeners = 4;
    private const int MaxConnections = 8;
    private const int MaxFailures = 3;
    private const int UpcomingSongs = 6;
    private const int ChunksInFlight = 8;
    private const long MaxCacheBytes = 500L * 1024 * 1024;
    private const long StartLeadNanos = 300_000_000L;
    private const long SettleNanos = 1_000_000_000L;
    private static readonly TimeSpan Tick = TimeSpan.FromMilliseconds(250);
    private static readonly TimeSpan BanTime = TimeSpan.FromMinutes(10);

    // Fields, because the nested Follower cannot see constructor parameters.
    private readonly ISyncPlayer player = player;
    private readonly Func<string, IEnumerable<string>> localFilesByTitle = localFilesByTitle;
    private readonly string cacheDirectory = cacheDirectory;
    private readonly object _lock = new();
    private readonly List<JoinPrompt> _waiting = [];
    private readonly ConcurrentDictionary<SyncConnection, string> _listeners = new();
    private readonly ConcurrentDictionary<(string Path, long Size, DateTime Written), string> _contentKeys = new();
    private CancellationTokenSource? _session;
    private Task _followTask = Task.CompletedTask;

    public event Action? Changed;

    public SyncRole Role { get; private set; }
    public string? Status { get; private set; }
    public string? HostAddress { get; private set; }
    public int HostPort { get; private set; }
    /// <summary>The number the listener shows while the host decides.</summary>
    public string? ListenerCode { get; private set; }
    public JoinPrompt? PendingJoin { get { lock (_lock) return _waiting.FirstOrDefault(); } }
    public IReadOnlyList<string> Devices => _listeners.Values.Order().ToList();
    public int OutputDelayMs { get; set; }
    /// <summary>How far the listener was off at the last check.</summary>
    public double LastErrorMs { get; private set; }

    private void Update(CancellationToken session, Action change)
    {
        lock (_lock)
        {
            if (session.IsCancellationRequested) return; // A session that ends late must not touch the next one.
            change();
        }
        Changed?.Invoke();
    }

    // ---------------------------------------------------------------- host

    public void StartHost()
    {
        Stop();
        var session = new CancellationTokenSource();
        var token = session.Token;
        var address = bindAddress ?? IPAddress.Any;
        var listener = OpenListener(address);
        int port = ((IPEndPoint)listener.LocalEndpoint).Port;
        UdpClock clock;
        try { clock = new UdpClock(address, port); }
        catch { listener.Stop(); throw; }
        var clockKeys = new ConcurrentDictionary<IPAddress, List<byte[]>>();
        object clockKeysLock = new();
        token.Register(() =>
        {
            listener.Stop();
            clock.Dispose();
        });
        _session = session;
        Update(token, () =>
        {
            Role = SyncRole.Host;
            HostPort = port;
            HostAddress = $"{LanAddress()}:{port}";
            Status = "Waiting for devices";
        });

        RunThread(() =>
        {
            while (!token.IsCancellationRequested)
            {
                try
                {
                    clock.RespondOnce((ip, body, tag) =>
                    {
                        byte[][] candidates;
                        lock (clockKeysLock)
                        {
                            if (!clockKeys.TryGetValue(ip, out var list)) return null;
                            candidates = [.. list];
                        }
                        return candidates.FirstOrDefault(k => SyncCrypto.VerifyClockPacket(k, body, tag));
                    });
                }
                catch (SocketException) { } // Timeout: nobody asked.
                catch (ObjectDisposedException) { return; }
            }
        });
        RunThread(() => AcceptLoop(listener, clockKeys, clockKeysLock, token));
    }

    private static TcpListener OpenListener(IPAddress address)
    {
        for (int port = SyncProtocolConstants.DefaultPortStart; port <= SyncProtocolConstants.DefaultPortEnd; port++)
        {
            var listener = new TcpListener(address, port) { ExclusiveAddressUse = true };
            try { listener.Start(16); return listener; }
            catch (SocketException) { listener.Stop(); }
        }
        throw new IOException("No free port for Listen Together");
    }

    private void AcceptLoop(TcpListener listener, ConcurrentDictionary<IPAddress, List<byte[]>> clockKeys, object clockKeysLock, CancellationToken token)
    {
        var failures = new ConcurrentDictionary<IPAddress, (int Count, DateTime Last)>();
        int open = 0;
        while (!token.IsCancellationRequested)
        {
            SyncConnection conn;
            try { conn = new SyncConnection(listener.AcceptTcpClient()); }
            catch (Exception) when (token.IsCancellationRequested) { return; }
            catch (Exception) { Thread.Sleep(50); continue; } // One bad connection must not end the session.

            var nowUtc = DateTime.UtcNow;
            foreach (var stale in failures.Where(kv => nowUtc - kv.Value.Last >= BanTime).Select(kv => kv.Key).ToList())
                failures.TryRemove(stale, out _);

            var (count, last) = failures.GetValueOrDefault(conn.RemoteAddress);
            bool banned = count >= MaxFailures && nowUtc - last < BanTime;
            if (banned || Volatile.Read(ref open) >= MaxConnections || _listeners.Count >= MaxListeners)
            {
                conn.Dispose();
                continue;
            }
            if (count >= MaxFailures) failures.TryRemove(conn.RemoteAddress, out _);
            Interlocked.Increment(ref open);
            RunThread(() =>
            {
                try
                {
                    if (ServeListener(conn, clockKeys, clockKeysLock, token)) failures.TryRemove(conn.RemoteAddress, out _);
                    else failures.AddOrUpdate(conn.RemoteAddress, (1, DateTime.UtcNow), (_, old) => (old.Count + 1, DateTime.UtcNow));
                }
                finally { Interlocked.Decrement(ref open); }
            });
        }
    }

    /// <summary>Returns false when the device was not let in.</summary>
    private bool ServeListener(SyncConnection conn, ConcurrentDictionary<IPAddress, List<byte[]>> clockKeys, object clockKeysLock, CancellationToken token)
    {
        var served = new ConcurrentDictionary<long, SyncTrack>();
        JoinPrompt? prompt = null;
        byte[]? clockKey = null;
        using var closeOnStop = token.Register(conn.Dispose);
        try
        {
            var keys = SyncHandshake.Host(conn, deviceName, false, (name, code, decision) =>
            {
                prompt = new JoinPrompt(name, code, decision);
                Update(token, () => _waiting.Add(prompt));
            }, out string listenerName);
            Update(token, () => _waiting.Remove(prompt!));
            if (keys == null) return false;

            clockKey = keys.KeyClock;
            lock (clockKeysLock)
            {
                clockKeys.GetOrAdd(conn.RemoteAddress, _ => []).Add(clockKey);
            }
            _listeners[conn] = listenerName;
            Update(token, () => Status = null);
            _ = Task.Run(() => SendUpdates(conn, served));
            while (true)
            {
                switch (conn.Receive())
                {
                    case SyncMessage.ChunkRequest request:
                        conn.Send(new SyncMessage.Chunk(request.TrackId, request.Offset, ReadSlice(served.GetValueOrDefault(request.TrackId), request)));
                        break;
                    case SyncMessage.Ready ready:
                        // The current song has arrived, so send the next one ahead of time.
                        var upcoming = TakeSnapshot().Upcoming;
                        if (upcoming.Count > 1 && upcoming[0].TrackId == ready.TrackId) Offer(conn, upcoming[1], served);
                        break;
                    case SyncMessage.Bye:
                        return true;
                }
            }
        }
        catch (Exception)
        {
            return clockKey != null; // Connection lost, or the session ended.
        }
        finally
        {
            conn.Dispose();
            _listeners.TryRemove(conn, out _);
            // Only its own key: another device behind the same NAT may still be connected.
            if (clockKey != null)
            {
                lock (clockKeysLock)
                {
                    if (clockKeys.TryGetValue(conn.RemoteAddress, out var list))
                    {
                        list.Remove(clockKey);
                        if (list.Count == 0) clockKeys.TryRemove(conn.RemoteAddress, out _);
                    }
                }
            }
            Update(token, () => { if (prompt != null) _waiting.Remove(prompt); });
        }
    }

    private SyncSnapshot TakeSnapshot() => player.RunAsync(() => player.Snapshot(UpcomingSongs)).GetAwaiter().GetResult();

    /// <summary>
    /// Keeps one device up to date until its connection closes. Each device has its own loop, because
    /// sending to one that lost its Wi-Fi can block for a long time.
    /// </summary>
    private async Task SendUpdates(SyncConnection conn, ConcurrentDictionary<long, SyncTrack> served)
    {
        try
        {
            SyncSnapshot? sent = null;
            for (int tick = 0; ; tick++)
            {
                var now = await player.RunAsync(() => player.Snapshot(UpcomingSongs));
                if (sent == null || CurrentTrackId(now) != CurrentTrackId(sent)) SendCurrentTrack(conn, now, served);
                // The regular state, once a second, also carries seeks and speed changes.
                else if (now.IsPlaying != sent.IsPlaying || tick % 4 == 0) conn.Send(StateOf(now));
                sent = now;
                await Task.Delay(Tick);
            }
        }
        catch (Exception) { conn.Dispose(); }
    }

    private static long CurrentTrackId(SyncSnapshot now) => now.Upcoming.Count > 0 ? now.Upcoming[0].TrackId : -1L;

    private void SendCurrentTrack(SyncConnection conn, SyncSnapshot now, ConcurrentDictionary<long, SyncTrack> served)
    {
        var allowedIds = now.Upcoming.Select(t => t.TrackId).ToHashSet();
        foreach (long staleId in served.Keys.Where(id => !allowedIds.Contains(id)).ToList())
            served.TryRemove(staleId, out _);
        var entries = now.Upcoming
            .Select(t => (Track: t, Key: ContentKey(t.FilePath)))
            .Where(t => t.Key != null)
            .Select(t => new SyncQueueEntry(t.Track.TrackId, Limit(t.Track.Title), Limit(t.Track.Artist), Limit(t.Track.Album), t.Track.DurationMs, t.Key!))
            .ToList();
        conn.Send(new SyncMessage.Queue(now.AtNanos, entries));
        if (now.Upcoming.Count > 0) Offer(conn, now.Upcoming[0], served);
        conn.Send(StateOf(now));
    }

    // Tags can be longer than the protocol allows; avoid splitting UTF-16 surrogate pairs.
    private static string Limit(string text)
    {
        if (text.Length <= 250) return text;
        int end = char.IsHighSurrogate(text[249]) ? 249 : 250;
        return text[..end];
    }

    private static SyncMessage.State StateOf(SyncSnapshot now) => new(
        CurrentTrackId(now), now.IsPlaying, now.AtNanos, now.PositionMs, now.Rate, 0L);

    private void Offer(SyncConnection conn, SyncTrack track, ConcurrentDictionary<long, SyncTrack> served)
    {
        if (ContentKey(track.FilePath) is not { } key) return;
        long size;
        try { size = new FileInfo(track.FilePath).Length; }
        catch (Exception) { return; }
        if (size <= 0) return;
        served[track.TrackId] = track;
        conn.Send(new SyncMessage.TrackOffer(track.TrackId, key, size, "audio/*"));
    }

    /// <summary>An empty answer says the song is not available.</summary>
    private static byte[] ReadSlice(SyncTrack? track, SyncMessage.ChunkRequest request)
    {
        if (track == null) return [];
        try
        {
            using var file = new FileStream(track.FilePath, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete);
            file.Position = request.Offset;
            byte[] bytes = new byte[request.Length];
            int read = file.ReadAtLeast(bytes, bytes.Length, throwOnEndOfStream: false);
            return bytes[..read];
        }
        catch (Exception) { return []; }
    }

    /// <summary>Null when the file cannot be read.</summary>
    private string? ContentKey(string path)
    {
        try
        {
            var file = new FileInfo(path);
            if (!file.Exists || file.Length == 0) return null;
            return _contentKeys.GetOrAdd((path, file.Length, file.LastWriteTimeUtc), _ => SyncCrypto.ComputeContentKey(path));
        }
        catch (Exception) { return null; }
    }

    // ---------------------------------------------------------------- listener

    public void Join(string host, int port)
    {
        Stop();
        var session = new CancellationTokenSource();
        var token = session.Token;
        var previous = _followTask;
        _session = session;
        Update(token, () => { Role = SyncRole.Listener; Status = "Connecting"; });
        _followTask = Task.Run(async () =>
        {
            await previous; // Let it finish putting the player back.
            string? message;
            try { message = await FollowAsync(host, port, token); }
            catch (Exception) { message = "Session ended"; }
            Update(token, () => { Role = SyncRole.Off; ListenerCode = null; Status = message; });
        });
    }

    /// <summary>Follows a host until the session ends. Returns the text to show then.</summary>
    private async Task<string> FollowAsync(string host, int port, CancellationToken token)
    {
        SyncConnection conn;
        try { conn = SyncConnection.Connect(host, port); }
        catch (Exception) { return $"Could not connect to {host}:{port}"; }

        using (conn)
        {
            using var closeOnStop = token.Register(conn.Dispose);
            token.ThrowIfCancellationRequested();
            var keys = SyncHandshake.Listener(conn, appVersion, deviceName, code => Update(token, () =>
            {
                ListenerCode = code;
                Status = "Waiting for the host";
            }));
            Update(token, () => ListenerCode = null);
            if (keys == null) return "The host did not accept this device";

            using var ended = CancellationTokenSource.CreateLinkedTokenSource(token);
            using var clock = new UdpClock(bindAddress ?? IPAddress.Any, 0);
            Directory.CreateDirectory(cacheDirectory);
            await player.RunAsync(() => { player.BeginFollowing(); return true; });
            var follower = new Follower(this, conn, token);
            var clockThread = RunThread(() => PingLoop(clock, new IPEndPoint(conn.RemoteAddress, port), keys.KeyClock, follower, ended.Token));
            var control = Task.Run(async () =>
            {
                try
                {
                    for (int tick = 0; await follower.StepAsync(); tick++)
                    {
                        if (tick % 8 == 0) conn.Send(follower.Report());
                        await Task.Delay(Tick, ended.Token);
                    }
                }
                catch (Exception) { }
                finally { conn.Dispose(); } // The user picked a song of their own, or the player failed.
            });
            try
            {
                while (true)
                {
                    switch (conn.Receive())
                    {
                        case SyncMessage.Bye: return "The host ended the session";
                        case SyncMessage.Kick: return "Removed by the host";
                        case var message: follower.OnMessage(message); break;
                    }
                }
            }
            finally
            {
                ended.Cancel();
                await control;
                await clockThread;
                await player.RunAsync(() => { player.StopFollowing(); return true; });
                foreach (string file in Directory.EnumerateFiles(cacheDirectory, "*.bin*"))
                    try { File.Delete(file); } catch (IOException) { }
            }
        }
    }

    private static void PingLoop(UdpClock clock, IPEndPoint host, byte[] key, Follower follower, CancellationToken token)
    {
        for (int pings = 1; !token.IsCancellationRequested; pings++)
        {
            try
            {
                clock.SendPing(host, key);
                if (clock.ReceivePong(key, host) is { } sample) follower.RecordClock(sample);
            }
            catch (SocketException) { } // Lost packet: the next one follows.
            token.WaitHandle.WaitOne(pings < ClockSync.BurstSize ? 30 : 500);
        }
    }

    private sealed class IncomingTrack(SyncQueueEntry entry, ChunkStore? store, string? path)
    {
        public readonly SyncQueueEntry Entry = entry;
        public readonly ChunkStore? Store = store;
        public volatile string? Path = path;
    }

    /// <summary>
    /// Messages only update what is known. <see cref="StepAsync"/> alone decides what the player does, four times
    /// a second, so nothing starts before its file and clock are ready.
    /// </summary>
    private sealed class Follower(ListenTogether owner, SyncConnection conn, CancellationToken session)
    {
        private readonly ClockSync _clock = new();
        private readonly SyncController _controller = new();
        private readonly ConcurrentDictionary<long, IncomingTrack> _tracks = new();
        private volatile IReadOnlyList<SyncQueueEntry> _entries = [];
        private volatile SyncMessage.State? _host;
        private (long TrackId, float Rate, long SettledAt)? _playing;

        public void RecordClock(ClockSample sample) { lock (_clock) _clock.Record(sample); }

        public SyncMessage.Report Report()
        {
            lock (_clock) return new SyncMessage.Report((float)owner.LastErrorMs, owner.OutputDelayMs, (float)_clock.LastJitterMs);
        }

        public void OnMessage(SyncMessage message)
        {
            switch (message)
            {
                case SyncMessage.Queue queue: _entries = queue.Items; break;
                case SyncMessage.State state: _host = state; break;
                case SyncMessage.TrackOffer offer: OnOffer(offer); break;
                case SyncMessage.Chunk chunk: OnChunk(chunk); break;
            }
        }

        private string FileFor(string contentKey) => Path.Combine(owner.cacheDirectory, contentKey + ".bin");
        private string PartFileFor(string contentKey) => Path.Combine(owner.cacheDirectory, contentKey + ".bin.part");

        private void OnOffer(SyncMessage.TrackOffer offer)
        {
            var entry = _entries.FirstOrDefault(e => e.TrackId == offer.TrackId && e.ContentKey == offer.ContentKey);
            // The key becomes a file name, so it must be the hash it claims to be.
            if (entry == null || offer.ContentKey.Length != 64 || !offer.ContentKey.All(char.IsAsciiHexDigitLower)) return;
            if (_tracks.TryGetValue(offer.TrackId, out var known) && known.Entry.ContentKey == offer.ContentKey
                && (known.Path == null || File.Exists(known.Path)))
            {
                if (known.Path != null) conn.Send(new SyncMessage.Ready(offer.TrackId, entry.DurationMs));
                return;
            }

            string received = FileFor(offer.ContentKey);
            string partPath = PartFileFor(offer.ContentKey);
            string? path = owner.localFilesByTitle(entry.Title).Append(received)
                .FirstOrDefault(p => owner.ContentKey(p) == offer.ContentKey && new FileInfo(p).Length == offer.SizeBytes);
            if (path != null)
            {
                _tracks[offer.TrackId] = new IncomingTrack(entry, null, path);
                conn.Send(new SyncMessage.HaveTrack(offer.TrackId, HaveStatus.Full, offer.SizeBytes));
                conn.Send(new SyncMessage.Ready(offer.TrackId, entry.DurationMs));
                return;
            }
            if (offer.SizeBytes is < 1 or > MaxCacheBytes) return;
            MakeRoom(offer.SizeBytes);
            File.Delete(received);
            File.Delete(partPath);
            // shortcut: waits for the whole file, play while loading if big files take too long
            var track = new IncomingTrack(entry, new ChunkStore(offer.ContentKey, offer.SizeBytes), null);
            _tracks[offer.TrackId] = track;
            conn.Send(new SyncMessage.HaveTrack(offer.TrackId, HaveStatus.None, 0));
            for (int i = 0; i < ChunksInFlight; i++) RequestNext(track);
        }

        /// <summary>Deletes the oldest received songs. The one that plays is open, so Windows keeps it.</summary>
        private void MakeRoom(long needed)
        {
            var files = new DirectoryInfo(owner.cacheDirectory).GetFiles("*.bin").OrderBy(f => f.LastWriteTimeUtc).ToList();
            long total = files.Sum(f => f.Length) + needed;
            foreach (var file in files.TakeWhile(_ => total > MaxCacheBytes))
            {
                try { long size = file.Length; file.Delete(); total -= size; }
                catch (IOException) { }
            }
        }

        private void OnChunk(SyncMessage.Chunk chunk)
        {
            if (!_tracks.TryGetValue(chunk.TrackId, out var track) || track.Store is not { } store || track.Path != null) return;
            if (chunk.Bytes.Length == 0)
            {
                _tracks.TryRemove(chunk.TrackId, out _); // Not available now; a later offer starts again.
                return;
            }
            if (chunk.Offset < 0 || chunk.Offset > store.TotalSizeBytes || chunk.Bytes.Length > store.TotalSizeBytes - chunk.Offset) return;
            string partPath = PartFileFor(store.ContentKey);
            string finalPath = FileFor(store.ContentKey);
            using (var file = new FileStream(partPath, FileMode.OpenOrCreate, FileAccess.Write))
            {
                file.Position = chunk.Offset;
                file.Write(chunk.Bytes);
            }
            store.MarkReceived(chunk.Offset, chunk.Bytes.Length);
            if (!store.IsComplete())
            {
                long expectedEnd = Math.Min(
                    store.TotalSizeBytes,
                    ((chunk.Offset / SyncProtocolConstants.MaxChunkBytes) + 1L) * SyncProtocolConstants.MaxChunkBytes);
                long actualEnd = chunk.Offset + chunk.Bytes.Length;
                if (actualEnd < expectedEnd)
                {
                    int remaining = (int)Math.Min(expectedEnd - actualEnd, SyncProtocolConstants.MaxChunkBytes);
                    conn.Send(new SyncMessage.ChunkRequest(chunk.TrackId, actualEnd, remaining));
                }
                else
                {
                    RequestNext(track);
                }
                return;
            }
            var info = new FileInfo(partPath);
            if (!info.Exists || info.Length != store.TotalSizeBytes || SyncCrypto.ComputeContentKey(partPath) != store.ContentKey)
            {
                try { File.Delete(partPath); } catch (IOException) { }
                _tracks.TryRemove(chunk.TrackId, out _);
                return;
            }
            File.Move(partPath, finalPath, overwrite: true);
            track.Path = finalPath;
            conn.Send(new SyncMessage.Ready(chunk.TrackId, track.Entry.DurationMs));
        }

        private void RequestNext(IncomingTrack track)
        {
            if (track.Store?.NextRequest() is { } part)
                conn.Send(new SyncMessage.ChunkRequest(track.Entry.TrackId, part.Offset, part.Length));
        }

        /// <summary>Returns false when the user chose a song of their own, which ends the session.</summary>
        public Task<bool> StepAsync() => owner.player.RunAsync(Step);

        private bool Step()
        {
            var player = owner.player;
            if (!player.IsFollowing) return false;
            if (_host is not { } host) return true;

            long now = SyncClock.NowNanos;
            long? hostNow;
            lock (_clock) hostNow = _clock.IsSynced ? _clock.HostTimeNanos(now) : null;
            var track = _tracks.GetValueOrDefault(host.TrackId);
            if (!host.IsPlaying || track?.Path is not { } path || hostNow is not { } hostNanos)
            {
                if (_playing != null) player.PauseFollowing();
                _playing = null;
                Show(!host.IsPlaying ? "Paused by the host" : track?.Path == null ? "Loading the song" : "Syncing the clock");
                return true;
            }

            var timeline = new PlaybackTimeline(host.TrackId, true, host.AnchorHostNanos, host.AnchorPositionMs, host.Rate);
            if (_playing is not { } playing || playing.TrackId != host.TrackId || playing.Rate != host.Rate)
            {
                var entry = track.Entry;
                long position = Math.Max(0, timeline.PositionAt(hostNanos + StartLeadNanos) + owner.OutputDelayMs);
                player.PlayScheduled(new SyncTrack(entry.TrackId, entry.Title, entry.Artist, entry.Album, entry.DurationMs, path),
                    now + StartLeadNanos, position, host.Rate);
                _controller.Reset();
                _playing = (host.TrackId, host.Rate, now + StartLeadNanos + SettleNanos);
                Show("Following");
                return true;
            }
            if (now < playing.SettledAt) return true;

            switch (_controller.Evaluate(timeline, hostNanos, now, player.LivePositionMs, owner.OutputDelayMs))
            {
                case SyncCorrection.HardSeek seek:
                    player.SetRateNudge(1f);
                    player.SeekFollowing(seek.TargetMs);
                    _playing = playing with { SettledAt = now + SettleNanos };
                    owner.LastErrorMs = seek.ErrorMs;
                    Show("Following");
                    break;
                case SyncCorrection.Nudge nudge:
                    player.SetRateNudge(nudge.Factor);
                    owner.LastErrorMs = nudge.ErrorMs;
                    Show($"Following, {nudge.ErrorMs:0} ms off");
                    break;
                default:
                    player.SetRateNudge(1f);
                    owner.LastErrorMs = 0;
                    Show("Following, in sync");
                    break;
            }
            return true;
        }

        private void Show(string status)
        {
            if (owner.Status != status) owner.Update(session, () => owner.Status = status);
        }
    }

    // ---------------------------------------------------------------- both

    public void Stop()
    {
        CancellationTokenSource? session;
        lock (_lock)
        {
            session = _session;
            _session = null;
            foreach (var prompt in _waiting) prompt.Decision.TrySetResult(false);
            _waiting.Clear();
            Role = SyncRole.Off;
            Status = HostAddress = ListenerCode = null;
        }
        if (session == null) return;
        // Sending the goodbye and closing sockets can block, and this is called from the UI.
        Task.Run(session.Cancel).Wait(1_000);
        session.Dispose();
        Changed?.Invoke();
    }

    public void Answer(JoinPrompt prompt, bool allow)
    {
        lock (_lock) _waiting.Remove(prompt);
        prompt.Decision.TrySetResult(allow);
        Changed?.Invoke();
    }

    private static Task RunThread(Action action) =>
        Task.Factory.StartNew(action, CancellationToken.None, TaskCreationOptions.LongRunning, TaskScheduler.Default);

    /// <summary>The address other devices can reach. Virtual adapters and VPNs usually have no gateway.</summary>
    private static string LanAddress() =>
        NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up
                && n.NetworkInterfaceType is NetworkInterfaceType.Wireless80211 or NetworkInterfaceType.Ethernet)
            .Select(n => (Adapter: n, Ip: n.GetIPProperties()))
            .Where(n => n.Ip.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any)))
            .OrderBy(n => n.Adapter.Description.Contains("Virtual", StringComparison.OrdinalIgnoreCase))
            .SelectMany(n => n.Ip.UnicastAddresses)
            .FirstOrDefault(a => a.Address.AddressFamily == AddressFamily.InterNetwork)?.Address.ToString() ?? "127.0.0.1";

    public void Dispose() => Stop();
}
