using System;
using System.Buffers.Binary;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Threading.Tasks;

namespace VoidPlayer.WinUI.Services.Sync;

public static class SyncClock
{
    /// <summary>Steady clock of this PC. Clock sync works out the difference to the host's clock.</summary>
    public static long NowNanos => Stopwatch.GetElapsedTime(0).Ticks * 100L;
}

/// <summary>Framed TCP connection: plain until <see cref="EnableEncryption"/>, then AES-256-GCM.</summary>
public sealed class SyncConnection : IDisposable
{
    private const int UnauthenticatedTimeoutMs = 15_000;
    private const int SessionTimeoutMs = 30_000;

    private readonly TcpClient _client;
    private readonly NetworkStream _stream;
    private readonly BufferedStream _input;
    private readonly object _writeLock = new();
    private SyncFrameCipher? _rx;
    private SyncFrameCipher? _tx;

    public IPAddress RemoteAddress { get; }

    public SyncConnection(TcpClient client)
    {
        _client = client;
        client.NoDelay = true;
        client.SendTimeout = UnauthenticatedTimeoutMs;
        var address = ((IPEndPoint)client.Client.RemoteEndPoint!).Address;
        RemoteAddress = address.IsIPv4MappedToIPv6 ? address.MapToIPv4() : address;
        _stream = client.GetStream();
        _stream.ReadTimeout = UnauthenticatedTimeoutMs;
        _input = new BufferedStream(_stream);
    }

    public static SyncConnection Connect(string host, int port)
    {
        var client = new TcpClient();
        try
        {
            if (!client.ConnectAsync(host, port).Wait(5_000)) throw new IOException("Connection timed out");
            return new SyncConnection(client);
        }
        catch
        {
            client.Dispose();
            throw;
        }
    }

    public void EnableEncryption(byte[] rxKey, byte rxDirection, byte[] txKey, byte txDirection)
    {
        _rx = new SyncFrameCipher(rxKey, rxDirection);
        _tx = new SyncFrameCipher(txKey, txDirection);
        ResetReadTimeout();
    }

    public void SetReadTimeout(int milliseconds) => _stream.ReadTimeout = milliseconds;
    public void ResetReadTimeout() => SetReadTimeout(SessionTimeoutMs);

    public void Send(SyncMessage message)
    {
        byte[] plain = SyncCodec.EncodePayload(message);
        byte type = (byte)message.Type;
        // The cipher numbers each frame, so frames must be encrypted in the order they are sent.
        lock (_writeLock)
        {
            byte[] payload = _tx?.Encrypt(plain, [type]) ?? plain;
            int bodyLength = 1 + payload.Length;
            if (bodyLength > SyncProtocolConstants.MaxFrameBytes)
                throw new SyncCodecException($"Frame exceeds MaxFrameBytes: {bodyLength}");
            byte[] frame = new byte[4 + bodyLength];
            BinaryPrimitives.WriteInt32BigEndian(frame, bodyLength);
            frame[4] = type;
            payload.CopyTo(frame, 5);
            _stream.Write(frame);
        }
    }

    /// <summary>Waits for a message. Throws when the connection ends or breaks the protocol.</summary>
    public SyncMessage Receive()
    {
        Span<byte> header = stackalloc byte[5];
        _input.ReadExactly(header);
        int bodyLength = BinaryPrimitives.ReadInt32BigEndian(header);
        if (bodyLength < 1 || bodyLength > SyncProtocolConstants.MaxFrameBytes)
            throw new SyncCodecException($"Invalid frame length: {bodyLength}");
        byte type = header[4];
        if (!Enum.IsDefined((SyncMessageType)type))
            throw new SyncCodecException($"Unknown message type: 0x{type:X2}");
        byte[] payload = new byte[bodyLength - 1];
        _input.ReadExactly(payload);
        return SyncCodec.DecodePayload((SyncMessageType)type, _rx?.Decrypt(payload, [type]) ?? payload);
    }

    public T Receive<T>() where T : SyncMessage =>
        Receive() as T ?? throw new SyncCodecException($"Expected {typeof(T).Name}");

    public void Dispose() => _client.Dispose();
}

public static class SyncHandshake
{
    private const int ApprovalSeconds = 60;
    private const int ApprovalWaitMs = 70_000; // Longer than the host's question stays open.

    /// <summary>Returns the session keys, or null when the device was not let in.</summary>
    public static SyncCrypto.SessionKeys? Host(
        SyncConnection conn, string sessionName, bool isPlaying, Action<string, string, TaskCompletionSource<bool>> askUser, out string deviceName)
    {
        deviceName = "";
        var hello = conn.Receive<SyncMessage.Hello>();
        conn.Send(new SyncMessage.HelloAck(SyncProtocolConstants.ProtoVersion, sessionName, isPlaying));
        if (hello.ProtoVersion != SyncProtocolConstants.ProtoVersion) return null;

        byte[] listenerKey = conn.Receive<SyncMessage.KeyExchangeInit>().PublicKeyDer;
        using var pair = SyncCrypto.CreateEphemeralKeyPair();
        byte[] hostKey = pair.ExportSubjectPublicKeyInfo();
        byte[] hostNonce = SyncCrypto.GenerateNonce();
        conn.Send(new SyncMessage.KeyExchangeResponse(hostKey, SyncCrypto.ComputeCommitment(hostNonce, hostKey, listenerKey)));
        byte[] listenerNonce = conn.Receive<SyncMessage.KeyExchangeNonce>().Nonce;
        if (listenerNonce.Length != SyncCrypto.NonceBytes) return null;
        conn.Send(new SyncMessage.KeyExchangeReveal(hostNonce));

        var keys = SyncCrypto.DeriveSessionKeys(pair, listenerKey, listenerNonce, hostNonce);
        conn.EnableEncryption(
            keys.KeyListenerToHost, SyncFrameCipher.DirListenerToHost,
            keys.KeyHostToListener, SyncFrameCipher.DirHostToListener);

        deviceName = conn.Receive<SyncMessage.JoinRequest>().DeviceName;
        var decision = new TaskCompletionSource<bool>(TaskCreationOptions.RunContinuationsAsynchronously);
        askUser(deviceName, SyncCrypto.ComputeNumericCode(listenerKey, hostKey, listenerNonce, hostNonce), decision);
        bool accepted = decision.Task.Wait(TimeSpan.FromSeconds(ApprovalSeconds)) && decision.Task.Result;
        conn.Send(accepted
            ? new SyncMessage.JoinResult(true, "Accepted", $"listener-{Guid.NewGuid().ToString("N")[..8]}")
            : new SyncMessage.JoinResult(false, "Denied by host", ""));
        return accepted ? keys : null;
    }

    public static SyncCrypto.SessionKeys? Listener(SyncConnection conn, string appVersion, string deviceName, Action<string> showCode)
    {
        conn.Send(new SyncMessage.Hello(SyncProtocolConstants.ProtoVersion, appVersion, deviceName, "windows"));
        if (conn.Receive<SyncMessage.HelloAck>().ProtoVersion != SyncProtocolConstants.ProtoVersion) return null;

        using var pair = SyncCrypto.CreateEphemeralKeyPair();
        byte[] listenerKey = pair.ExportSubjectPublicKeyInfo();
        byte[] listenerNonce = SyncCrypto.GenerateNonce();
        conn.Send(new SyncMessage.KeyExchangeInit(listenerKey));
        var response = conn.Receive<SyncMessage.KeyExchangeResponse>();
        conn.Send(new SyncMessage.KeyExchangeNonce(listenerNonce));
        byte[] hostNonce = conn.Receive<SyncMessage.KeyExchangeReveal>().Nonce;
        if (hostNonce.Length != SyncCrypto.NonceBytes)
            throw new CryptographicException($"Invalid host nonce length: {hostNonce.Length}");
        if (!SyncCrypto.VerifyCommitment(response.Commitment, hostNonce, response.PublicKeyDer, listenerKey))
            throw new CryptographicException("Host commitment verification failed");

        // Comparing this number on both screens is what proves who the host is.
        showCode(SyncCrypto.ComputeNumericCode(listenerKey, response.PublicKeyDer, listenerNonce, hostNonce));
        var keys = SyncCrypto.DeriveSessionKeys(pair, response.PublicKeyDer, listenerNonce, hostNonce);
        conn.EnableEncryption(
            keys.KeyHostToListener, SyncFrameCipher.DirHostToListener,
            keys.KeyListenerToHost, SyncFrameCipher.DirListenerToHost);

        conn.Send(new SyncMessage.JoinRequest(deviceName));
        conn.SetReadTimeout(ApprovalWaitMs);
        bool accepted = conn.Receive<SyncMessage.JoinResult>().Accepted;
        conn.ResetReadTimeout();
        return accepted ? keys : null;
    }
}

/// <summary>Signed UDP clock packets: u32 seq, i64 t1, i64 t2, i64 t3, 16-byte tag (big endian).</summary>
public sealed class UdpClock : IDisposable
{
    private const int BodyBytes = 28;
    private const int PacketBytes = BodyBytes + SyncCrypto.ClockTagBytes;

    private readonly UdpClient _udp;
    private int _sentSeq;
    private long _lastSentT1;
    private readonly System.Collections.Concurrent.ConcurrentDictionary<IPEndPoint, int> _lastSeqBySender = new();

    public UdpClock(IPAddress bindAddress, int port)
    {
        _udp = new UdpClient(new IPEndPoint(bindAddress, port));
        _udp.Client.ReceiveTimeout = 1_000;
        // Otherwise Windows makes the next receive fail when an earlier packet could not be delivered.
        const int sioUdpConnReset = -1744830452;
        if (OperatingSystem.IsWindows()) _udp.Client.IOControl(sioUdpConnReset, [0, 0, 0, 0], null);
    }

    public void SendPing(IPEndPoint host, byte[] key)
    {
        long t1 = SyncClock.NowNanos;
        Volatile.Write(ref _lastSentT1, t1);
        Send(host, key, ++_sentSeq, t1, 0L, 0L);
    }

    /// <summary>Answers one ping using the candidate key whose tag verifies. Throws a timeout when none came.</summary>
    public void RespondOnce(Func<IPAddress, byte[]?> keyFor) =>
        RespondOnce((ip, body, tag) => keyFor(ip) is { } k && SyncCrypto.VerifyClockPacket(k, body, tag) ? k : null);

    public void RespondOnce(Func<IPAddress, byte[], byte[], byte[]?> keyMatcher)
    {
        IPEndPoint? sender = null;
        byte[] packet = _udp.Receive(ref sender);
        long t2 = SyncClock.NowNanos;
        if (packet.Length != PacketBytes) return;
        byte[] body = packet[..BodyBytes];
        byte[] tag = packet[BodyBytes..];
        if (keyMatcher(sender.Address, body, tag) is not { } key) return;

        int seq = BinaryPrimitives.ReadInt32BigEndian(body);
        long t1 = BinaryPrimitives.ReadInt64BigEndian(body.AsSpan(4));
        if (_lastSeqBySender.TryGetValue(sender, out int prevSeq) && seq - prevSeq <= 0) return;
        _lastSeqBySender[sender] = seq;
        Send(sender, key, seq, t1, t2, SyncClock.NowNanos);
    }

    /// <summary>
    /// Waits for the answer to the last ping. Skips late answers to earlier ones: reading those instead
    /// would leave every next answer waiting in the socket, which looks like a slow network.
    /// </summary>
    public ClockSample? ReceivePong(byte[] key, IPEndPoint? expectedHost = null)
    {
        long end = SyncClock.NowNanos + 1_000_000_000L;
        while (true)
        {
            long remainingMs = (end - SyncClock.NowNanos) / 1_000_000L;
            if (remainingMs <= 0) return null;
            _udp.Client.ReceiveTimeout = (int)Math.Clamp(remainingMs, 1, 1_000);
            IPEndPoint? sender = null;
            byte[] packet = _udp.Receive(ref sender);
            long t4 = SyncClock.NowNanos;
            if (expectedHost != null && (!sender.Address.Equals(expectedHost.Address) || sender.Port != expectedHost.Port)) continue;
            if (Verify(packet, key) is { } pong && pong.Seq == _sentSeq && pong.T1 == Volatile.Read(ref _lastSentT1))
                return new ClockSample(pong.T1, pong.T2, pong.T3, t4);
        }
    }

    private void Send(IPEndPoint to, byte[] key, int seq, long t1, long t2, long t3)
    {
        byte[] body = new byte[BodyBytes];
        BinaryPrimitives.WriteInt32BigEndian(body, seq);
        BinaryPrimitives.WriteInt64BigEndian(body.AsSpan(4), t1);
        BinaryPrimitives.WriteInt64BigEndian(body.AsSpan(12), t2);
        BinaryPrimitives.WriteInt64BigEndian(body.AsSpan(20), t3);
        _udp.Send([.. body, .. SyncCrypto.SignClockPacket(key, body)], PacketBytes, to);
    }

    private static (int Seq, long T1, long T2, long T3)? Verify(byte[] packet, byte[] key)
    {
        if (packet.Length != PacketBytes) return null;
        byte[] body = packet[..BodyBytes];
        if (!SyncCrypto.VerifyClockPacket(key, body, packet[BodyBytes..])) return null;
        return (BinaryPrimitives.ReadInt32BigEndian(body), BinaryPrimitives.ReadInt64BigEndian(body.AsSpan(4)),
            BinaryPrimitives.ReadInt64BigEndian(body.AsSpan(12)), BinaryPrimitives.ReadInt64BigEndian(body.AsSpan(20)));
    }

    public void Dispose() => _udp.Dispose();
}
