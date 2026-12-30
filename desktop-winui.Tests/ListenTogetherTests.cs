using System.Net;
using System.Net.Sockets;
using VoidPlayer.WinUI.Services.Sync;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

/// <summary>Runs a real host and listener over loopback. Only the audio player is replaced.</summary>
public sealed class ListenTogetherTests : IDisposable
{
    private readonly string _dir = Directory.CreateTempSubdirectory("void-together").FullName;

    public void Dispose() => Directory.Delete(_dir, recursive: true);

    internal sealed class FakePlayer : ISyncPlayer
    {
        public List<SyncTrack> Queue = [];
        public bool Playing;
        public List<(SyncTrack Track, byte[] Bytes)> Played = [];
        private long _baseMs, _baseNanos;

        public Task<T> RunAsync<T>(Func<T> action)
        {
            lock (this) return Task.FromResult(action());
        }

        public SyncSnapshot Snapshot(int max) => new(Queue.Take(max).ToList(), Playing, LivePositionMs, 1f, SyncClock.NowNanos);
        public bool IsFollowing { get; set; }
        public bool Stopped;
        public void BeginFollowing() => IsFollowing = true;
        public void StopFollowing() { IsFollowing = false; Stopped = true; Playing = false; }
        public long LivePositionMs => Playing ? _baseMs + (SyncClock.NowNanos - _baseNanos) / 1_000_000 : _baseMs;

        public void PlayScheduled(SyncTrack track, long startAtNanos, long positionMs, float rate)
        {
            Played.Add((track, File.ReadAllBytes(track.FilePath)));
            (_baseMs, _baseNanos, Playing) = (positionMs, startAtNanos, true);
        }

        public void PauseFollowing() { _baseMs = LivePositionMs; Playing = false; }
        public void SeekFollowing(long positionMs) => (_baseMs, _baseNanos) = (positionMs, SyncClock.NowNanos);
        public void SetRateNudge(float factor) { }
        public void Play() { SeekFollowing(_baseMs); Playing = true; }
    }

    private ListenTogether Device(string name, FakePlayer player) =>
        new(player, _ => [], Path.Combine(_dir, name), "test", name, IPAddress.Loopback);

    private SyncTrack Song(long id, int bytes)
    {
        string path = Path.Combine(_dir, $"song-{id}.bin");
        byte[] content = new byte[bytes];
        new Random((int)id).NextBytes(content);
        File.WriteAllBytes(path, content);
        return new SyncTrack(id, $"Song {id}", "Artist", "Album", 200_000, path);
    }

    private static async Task WaitFor(string what, Func<bool> condition)
    {
        for (int i = 0; i < 400; i++)
        {
            if (condition()) return;
            await Task.Delay(20);
        }
        Assert.Fail($"Timed out waiting for: {what}");
    }

    [Fact]
    public async Task ListenerPlaysTheHostsSongsInTimeAndStopsWithIt()
    {
        var first = Song(1, 40 * 65_536 - 10);
        var second = Song(2, 100_000);
        var hostPlayer = new FakePlayer { Queue = [first, second] };
        var listenerPlayer = new FakePlayer();
        using var host = Device("host", hostPlayer);
        using var listener = Device("listener", listenerPlayer);
        hostPlayer.Play();
        host.StartHost();

        // Another device fails three times and is then refused. Others must still be able to join.
        for (int i = 0; i < 5; i++)
        {
            using (var stranger = new TcpClient(new IPEndPoint(IPAddress.Parse("127.0.0.2"), 0)))
                stranger.Connect(IPAddress.Loopback, host.HostPort);
            await Task.Delay(50);
        }

        listener.Join("127.0.0.1", host.HostPort);
        await WaitFor("same number on both screens", () => host.PendingJoin is { } p && p.Code == listener.ListenerCode);
        Assert.False(listenerPlayer.IsFollowing, "nothing may happen before approval");
        host.Answer(host.PendingJoin!, true);

        await WaitFor("first song", () => listenerPlayer.Played.Count == 1);
        Assert.Equal(File.ReadAllBytes(first.FilePath), listenerPlayer.Played[0].Bytes);
        Assert.Equal(["listener"], host.Devices);
        await Task.Delay(500);
        Assert.InRange(listenerPlayer.LivePositionMs - hostPlayer.LivePositionMs, -20, 20);

        hostPlayer.PauseFollowing();
        await WaitFor("pause", () => !listenerPlayer.Playing);
        lock (hostPlayer) hostPlayer.Queue = [second];
        hostPlayer.Play();
        await WaitFor("second song", () => listenerPlayer.Played.Count == 2);
        Assert.Equal(File.ReadAllBytes(second.FilePath), listenerPlayer.Played[1].Bytes);

        host.Stop();
        await WaitFor("end of the session", () => listener.Role == SyncRole.Off);
        Assert.True(listenerPlayer.Stopped);
        Assert.Empty(Directory.GetFiles(Path.Combine(_dir, "listener")));
    }

    [Fact]
    public async Task DeviceThatStopsReadingDoesNotHoldUpTheOthers()
    {
        var hostPlayer = new FakePlayer { Queue = [Song(1, 100_000)] };
        var listenerPlayer = new FakePlayer();
        using var host = Device("host", hostPlayer);
        using var listener = Device("listener", listenerPlayer);
        hostPlayer.Play();
        host.StartHost();

        using var stuck = SyncConnection.Connect("127.0.0.1", host.HostPort);
        var requests = Task.Run(() =>
        {
            SyncHandshake.Listener(stuck, "test", "stuck", _ => { });
            while (stuck.Receive() is not SyncMessage.TrackOffer) { }
            for (int i = 0; i < 400; i++) stuck.Send(new SyncMessage.ChunkRequest(1, 0, SyncProtocolConstants.MaxChunkBytes));
        });
        await WaitFor("stuck device", () => host.PendingJoin != null);
        host.Answer(host.PendingJoin!, true);
        await requests;
        await Task.Delay(1_000); // The host fills the network buffers and then waits.

        listener.Join("127.0.0.1", host.HostPort);
        await WaitFor("request", () => host.PendingJoin != null);
        host.Answer(host.PendingJoin!, true);
        await WaitFor("following", () => listenerPlayer.Playing);
        hostPlayer.PauseFollowing();
        await WaitFor("pause", () => !listenerPlayer.Playing);
    }

    [Fact]
    public void LateClockReplyDoesNotShiftTheNextOnes()
    {
        int port;
        using (var free = new UdpClient(new IPEndPoint(IPAddress.Loopback, 0))) port = ((IPEndPoint)free.Client.LocalEndPoint!).Port;
        using var host = new UdpClock(IPAddress.Loopback, port);
        using var listener = new UdpClock(IPAddress.Loopback, 0);
        byte[] key = new byte[32];
        var address = new IPEndPoint(IPAddress.Loopback, port);

        listener.SendPing(address, key);
        long secondPing = SyncClock.NowNanos;
        listener.SendPing(address, key);
        host.RespondOnce(_ => key);
        host.RespondOnce(_ => key);

        Assert.True(listener.ReceivePong(key)!.Value.T1LocalSendNanos >= secondPing);
    }

    [Fact]
    public async Task DeniedDeviceGetsNothing()
    {
        var hostPlayer = new FakePlayer { Queue = [Song(1, 1_000)] };
        var listenerPlayer = new FakePlayer();
        using var host = Device("host", hostPlayer);
        using var listener = Device("listener", listenerPlayer);
        hostPlayer.Play();
        host.StartHost();
        listener.Join("127.0.0.1", host.HostPort);
        await WaitFor("request", () => host.PendingJoin != null);
        host.Answer(host.PendingJoin!, false);
        await WaitFor("refusal", () => listener.Role == SyncRole.Off);
        Assert.Equal("The host did not accept this device", listener.Status);
        Assert.Empty(host.Devices);
        Assert.Empty(listenerPlayer.Played);
    }

    [Fact]
    public async Task PlayingAnOwnSongLeavesTheSession()
    {
        var hostPlayer = new FakePlayer { Queue = [Song(1, 1_000)] };
        var listenerPlayer = new FakePlayer();
        using var host = Device("host", hostPlayer);
        using var listener = Device("listener", listenerPlayer);
        hostPlayer.Play();
        host.StartHost();
        listener.Join("127.0.0.1", host.HostPort);
        await WaitFor("request", () => host.PendingJoin != null);
        host.Answer(host.PendingJoin!, true);
        await WaitFor("following", () => listenerPlayer.Playing);
        listenerPlayer.IsFollowing = false;
        await WaitFor("left", () => listener.Role == SyncRole.Off && host.Devices.Count == 0);
    }
}
