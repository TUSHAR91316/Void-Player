using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Security.Cryptography;
using System.Text;

namespace VoidPlayer.WinUI.Services.Sync;

public static class SyncProtocolConstants
{
    public const int ProtoVersion = 1;
    public const int MaxFrameBytes = 256 * 1024;
    public const int MaxChunkBytes = 64 * 1024;
    public const int MaxStringBytes = 1024;
    public const int MaxQueueItems = 1000;
    public const int DefaultPortStart = 47100;
    public const int DefaultPortEnd = 47199;
    public const string MdnsServiceType = "_voidplayer._tcp";
}

public enum SyncMessageType : byte
{
    Hello = 0x01,
    HelloAck = 0x02,
    KeyExchangeInit = 0x03,
    KeyExchangeResponse = 0x04,
    KeyExchangeNonce = 0x05,
    KeyExchangeReveal = 0x06,
    JoinRequest = 0x07,
    JoinResult = 0x08,
    State = 0x10,
    Queue = 0x11,
    TrackOffer = 0x12,
    HaveTrack = 0x13,
    ChunkRequest = 0x14,
    Chunk = 0x15,
    Ready = 0x16,
    Report = 0x17,
    Artwork = 0x18,
    Kick = 0x20,
    Bye = 0x21
}

public enum HaveStatus : byte
{
    None = 0,
    Partial = 1,
    Full = 2
}

public sealed record SyncQueueEntry(
    long TrackId,
    string Title,
    string Artist,
    string Album,
    long DurationMs,
    string ContentKey);

public abstract record SyncMessage(SyncMessageType Type)
{
    public sealed record Hello(int ProtoVersion, string AppVersion, string DeviceName, string Platform)
        : SyncMessage(SyncMessageType.Hello);

    public sealed record HelloAck(int ProtoVersion, string SessionName, bool IsPlaying, string? CurrentSongTitle = null)
        : SyncMessage(SyncMessageType.HelloAck);

    public sealed record KeyExchangeInit(byte[] PublicKeyDer)
        : SyncMessage(SyncMessageType.KeyExchangeInit);

    public sealed record KeyExchangeResponse(byte[] PublicKeyDer, byte[] Commitment)
        : SyncMessage(SyncMessageType.KeyExchangeResponse);

    public sealed record KeyExchangeNonce(byte[] Nonce)
        : SyncMessage(SyncMessageType.KeyExchangeNonce);

    public sealed record KeyExchangeReveal(byte[] Nonce)
        : SyncMessage(SyncMessageType.KeyExchangeReveal);

    public sealed record JoinRequest(string DeviceName, byte[]? RememberToken = null)
        : SyncMessage(SyncMessageType.JoinRequest);

    public sealed record JoinResult(bool Accepted, string Reason, string ListenerId)
        : SyncMessage(SyncMessageType.JoinResult);

    public sealed record State(long TrackId, bool IsPlaying, long AnchorHostNanos, long AnchorPositionMs, float Rate, long QueueVersion)
        : SyncMessage(SyncMessageType.State);

    public sealed record Queue(long QueueVersion, IReadOnlyList<SyncQueueEntry> Items)
        : SyncMessage(SyncMessageType.Queue);

    public sealed record TrackOffer(long TrackId, string ContentKey, long SizeBytes, string MimeType, float? ReplayGainDb = null)
        : SyncMessage(SyncMessageType.TrackOffer);

    public sealed record HaveTrack(long TrackId, HaveStatus Status, long BytesHave)
        : SyncMessage(SyncMessageType.HaveTrack);

    public sealed record ChunkRequest(long TrackId, long Offset, int Length)
        : SyncMessage(SyncMessageType.ChunkRequest);

    public sealed record Chunk(long TrackId, long Offset, byte[] Bytes)
        : SyncMessage(SyncMessageType.Chunk);

    public sealed record Ready(long TrackId, long BufferedMs)
        : SyncMessage(SyncMessageType.Ready);

    public sealed record Report(float MeasuredErrorMs, int OutputDelayMs, float RttMs)
        : SyncMessage(SyncMessageType.Report);

    public sealed record Artwork(long TrackId, byte[] Jpeg)
        : SyncMessage(SyncMessageType.Artwork);

    public sealed record Kick(string Reason) : SyncMessage(SyncMessageType.Kick);
    public sealed record Bye(string Reason) : SyncMessage(SyncMessageType.Bye);
}

public sealed class SyncCodecException(string message) : ArgumentException(message);

public static class SyncCodec
{
    public static byte[] EncodeFrame(SyncMessage message)
    {
        byte[] payload = EncodePayload(message);
        int bodyLen = 1 + payload.Length;
        if (bodyLen > SyncProtocolConstants.MaxFrameBytes)
            throw new SyncCodecException($"Frame exceeds MaxFrameBytes: {bodyLen}");

        byte[] outBytes = new byte[4 + bodyLen];
        BinaryPrimitives.WriteInt32BigEndian(outBytes.AsSpan(0, 4), bodyLen);
        outBytes[4] = (byte)message.Type;
        Buffer.BlockCopy(payload, 0, outBytes, 5, payload.Length);
        return outBytes;
    }

    public static SyncMessage DecodeFrame(byte[] frameBytes)
    {
        if (frameBytes.Length < 5)
            throw new SyncCodecException($"Frame too short: {frameBytes.Length}");
        int bodyLen = BinaryPrimitives.ReadInt32BigEndian(frameBytes.AsSpan(0, 4));
        if (bodyLen < 1 || bodyLen > SyncProtocolConstants.MaxFrameBytes)
            throw new SyncCodecException($"Invalid frame length: {bodyLen}");
        if (frameBytes.Length != 4 + bodyLen)
            throw new SyncCodecException($"Frame length mismatch: header={bodyLen} actual={frameBytes.Length - 4}");

        byte typeCode = frameBytes[4];
        if (!Enum.IsDefined(typeof(SyncMessageType), typeCode))
            throw new SyncCodecException($"Unknown message type: 0x{typeCode:X2}");

        return DecodePayload((SyncMessageType)typeCode, frameBytes.AsSpan(5));
    }

    public static byte[] EncodePayload(SyncMessage message)
    {
        using var ms = new MemoryStream();
        switch (message)
        {
            case SyncMessage.Hello m:
                WriteInt(ms, m.ProtoVersion);
                WriteString(ms, m.AppVersion);
                WriteString(ms, m.DeviceName);
                WriteString(ms, m.Platform);
                break;
            case SyncMessage.HelloAck m:
                WriteInt(ms, m.ProtoVersion);
                WriteString(ms, m.SessionName);
                WriteBool(ms, m.IsPlaying);
                WriteOptionalString(ms, m.CurrentSongTitle);
                break;
            case SyncMessage.KeyExchangeInit m:
                WriteBytes(ms, m.PublicKeyDer);
                break;
            case SyncMessage.KeyExchangeResponse m:
                WriteBytes(ms, m.PublicKeyDer);
                WriteBytes(ms, m.Commitment);
                break;
            case SyncMessage.KeyExchangeNonce m:
                WriteBytes(ms, m.Nonce);
                break;
            case SyncMessage.KeyExchangeReveal m:
                WriteBytes(ms, m.Nonce);
                break;
            case SyncMessage.JoinRequest m:
                WriteString(ms, m.DeviceName);
                WriteOptionalBytes(ms, m.RememberToken);
                break;
            case SyncMessage.JoinResult m:
                WriteBool(ms, m.Accepted);
                WriteString(ms, m.Reason);
                WriteString(ms, m.ListenerId);
                break;
            case SyncMessage.State m:
                WriteLong(ms, m.TrackId);
                WriteBool(ms, m.IsPlaying);
                WriteLong(ms, m.AnchorHostNanos);
                WriteLong(ms, m.AnchorPositionMs);
                WriteFloat(ms, m.Rate);
                WriteLong(ms, m.QueueVersion);
                break;
            case SyncMessage.Queue m:
                if (m.Items.Count > SyncProtocolConstants.MaxQueueItems)
                    throw new SyncCodecException($"Too many queue items: {m.Items.Count}");
                WriteLong(ms, m.QueueVersion);
                WriteInt(ms, m.Items.Count);
                foreach (var item in m.Items)
                {
                    WriteLong(ms, item.TrackId);
                    WriteString(ms, item.Title);
                    WriteString(ms, item.Artist);
                    WriteString(ms, item.Album);
                    WriteLong(ms, item.DurationMs);
                    WriteString(ms, item.ContentKey);
                }
                break;
            case SyncMessage.TrackOffer m:
                WriteLong(ms, m.TrackId);
                WriteString(ms, m.ContentKey);
                WriteLong(ms, m.SizeBytes);
                WriteString(ms, m.MimeType);
                WriteBool(ms, m.ReplayGainDb.HasValue);
                if (m.ReplayGainDb.HasValue) WriteFloat(ms, m.ReplayGainDb.Value);
                break;
            case SyncMessage.HaveTrack m:
                WriteLong(ms, m.TrackId);
                ms.WriteByte((byte)m.Status);
                WriteLong(ms, m.BytesHave);
                break;
            case SyncMessage.ChunkRequest m:
                if (m.Offset < 0 || m.Length <= 0 || m.Length > SyncProtocolConstants.MaxChunkBytes)
                    throw new SyncCodecException($"Invalid chunk request: offset={m.Offset} len={m.Length}");
                WriteLong(ms, m.TrackId);
                WriteLong(ms, m.Offset);
                WriteInt(ms, m.Length);
                break;
            case SyncMessage.Chunk m:
                if (m.Offset < 0 || m.Bytes.Length > SyncProtocolConstants.MaxChunkBytes)
                    throw new SyncCodecException($"Invalid chunk: offset={m.Offset} len={m.Bytes.Length}");
                WriteLong(ms, m.TrackId);
                WriteLong(ms, m.Offset);
                WriteBytes(ms, m.Bytes);
                break;
            case SyncMessage.Ready m:
                WriteLong(ms, m.TrackId);
                WriteLong(ms, m.BufferedMs);
                break;
            case SyncMessage.Report m:
                WriteFloat(ms, m.MeasuredErrorMs);
                WriteInt(ms, m.OutputDelayMs);
                WriteFloat(ms, m.RttMs);
                break;
            case SyncMessage.Artwork m:
                WriteLong(ms, m.TrackId);
                WriteBytes(ms, m.Jpeg);
                break;
            case SyncMessage.Kick m:
                WriteString(ms, m.Reason);
                break;
            case SyncMessage.Bye m:
                WriteString(ms, m.Reason);
                break;
            default:
                throw new SyncCodecException($"Unsupported message: {message.Type}");
        }
        return ms.ToArray();
    }

    public static SyncMessage DecodePayload(SyncMessageType type, ReadOnlySpan<byte> payload)
    {
        if (payload.Length >= SyncProtocolConstants.MaxFrameBytes)
            throw new SyncCodecException($"Payload exceeds MaxFrameBytes: {payload.Length}");

        int pos = 0;
        SyncMessage msg = type switch
        {
            SyncMessageType.Hello => new SyncMessage.Hello(ReadInt(payload, ref pos), ReadString(payload, ref pos), ReadString(payload, ref pos), ReadString(payload, ref pos)),
            SyncMessageType.HelloAck => new SyncMessage.HelloAck(ReadInt(payload, ref pos), ReadString(payload, ref pos), ReadBool(payload, ref pos), ReadOptionalString(payload, ref pos)),
            SyncMessageType.KeyExchangeInit => new SyncMessage.KeyExchangeInit(ReadBytes(payload, ref pos, 4096)),
            SyncMessageType.KeyExchangeResponse => new SyncMessage.KeyExchangeResponse(ReadBytes(payload, ref pos, 4096), ReadBytes(payload, ref pos, 128)),
            SyncMessageType.KeyExchangeNonce => new SyncMessage.KeyExchangeNonce(ReadBytes(payload, ref pos, 128)),
            SyncMessageType.KeyExchangeReveal => new SyncMessage.KeyExchangeReveal(ReadBytes(payload, ref pos, 128)),
            SyncMessageType.JoinRequest => new SyncMessage.JoinRequest(ReadString(payload, ref pos), ReadOptionalBytes(payload, ref pos, 512)),
            SyncMessageType.JoinResult => new SyncMessage.JoinResult(ReadBool(payload, ref pos), ReadString(payload, ref pos), ReadString(payload, ref pos)),
            SyncMessageType.State => new SyncMessage.State(ReadLong(payload, ref pos), ReadBool(payload, ref pos), ReadLong(payload, ref pos), ReadLong(payload, ref pos), ReadFloat(payload, ref pos), ReadLong(payload, ref pos)),
            SyncMessageType.Queue => DecodeQueue(payload, ref pos),
            SyncMessageType.TrackOffer => DecodeTrackOffer(payload, ref pos),
            SyncMessageType.HaveTrack => DecodeHaveTrack(payload, ref pos),
            SyncMessageType.ChunkRequest => DecodeChunkRequest(payload, ref pos),
            SyncMessageType.Chunk => DecodeChunk(payload, ref pos),
            SyncMessageType.Ready => new SyncMessage.Ready(ReadLong(payload, ref pos), ReadLong(payload, ref pos)),
            SyncMessageType.Report => new SyncMessage.Report(ReadFloat(payload, ref pos), ReadInt(payload, ref pos), ReadFloat(payload, ref pos)),
            SyncMessageType.Artwork => new SyncMessage.Artwork(ReadLong(payload, ref pos), ReadBytes(payload, ref pos, SyncProtocolConstants.MaxFrameBytes - 16)),
            SyncMessageType.Kick => new SyncMessage.Kick(ReadString(payload, ref pos)),
            SyncMessageType.Bye => new SyncMessage.Bye(ReadString(payload, ref pos)),
            _ => throw new SyncCodecException($"Unknown type: {type}")
        };
        if (pos != payload.Length)
            throw new SyncCodecException($"Trailing bytes ({payload.Length - pos}) in {type}");
        return msg;
    }

    private static SyncMessage.Queue DecodeQueue(ReadOnlySpan<byte> p, ref int pos)
    {
        long version = ReadLong(p, ref pos);
        int count = ReadInt(p, ref pos);
        if (count < 0 || count > SyncProtocolConstants.MaxQueueItems)
            throw new SyncCodecException($"Invalid queue count: {count}");
        var list = new List<SyncQueueEntry>(Math.Min(count, 64));
        for (int i = 0; i < count; i++)
        {
            list.Add(new SyncQueueEntry(
                ReadLong(p, ref pos),
                ReadString(p, ref pos),
                ReadString(p, ref pos),
                ReadString(p, ref pos),
                ReadLong(p, ref pos),
                ReadString(p, ref pos)));
        }
        return new SyncMessage.Queue(version, list);
    }

    private static SyncMessage.TrackOffer DecodeTrackOffer(ReadOnlySpan<byte> p, ref int pos)
    {
        long trackId = ReadLong(p, ref pos);
        string key = ReadString(p, ref pos);
        long size = ReadLong(p, ref pos);
        if (size < 0) throw new SyncCodecException($"Negative track size: {size}");
        string mime = ReadString(p, ref pos);
        bool hasGain = ReadBool(p, ref pos);
        float? gain = hasGain ? ReadFloat(p, ref pos) : null;
        return new SyncMessage.TrackOffer(trackId, key, size, mime, gain);
    }

    private static SyncMessage.HaveTrack DecodeHaveTrack(ReadOnlySpan<byte> p, ref int pos)
    {
        long trackId = ReadLong(p, ref pos);
        if (pos >= p.Length) throw new SyncCodecException("Truncated HaveStatus");
        byte code = p[pos++];
        if (!Enum.IsDefined(typeof(HaveStatus), code))
            throw new SyncCodecException($"Invalid HaveStatus: {code}");
        long bytesHave = ReadLong(p, ref pos);
        if (bytesHave < 0) throw new SyncCodecException($"Negative bytesHave: {bytesHave}");
        return new SyncMessage.HaveTrack(trackId, (HaveStatus)code, bytesHave);
    }

    private static SyncMessage.ChunkRequest DecodeChunkRequest(ReadOnlySpan<byte> p, ref int pos)
    {
        long trackId = ReadLong(p, ref pos);
        long offset = ReadLong(p, ref pos);
        int length = ReadInt(p, ref pos);
        if (offset < 0 || length <= 0 || length > SyncProtocolConstants.MaxChunkBytes)
            throw new SyncCodecException($"Invalid chunk request: offset={offset} len={length}");
        return new SyncMessage.ChunkRequest(trackId, offset, length);
    }

    private static SyncMessage.Chunk DecodeChunk(ReadOnlySpan<byte> p, ref int pos)
    {
        long trackId = ReadLong(p, ref pos);
        long offset = ReadLong(p, ref pos);
        if (offset < 0) throw new SyncCodecException($"Negative chunk offset: {offset}");
        byte[] bytes = ReadBytes(p, ref pos, SyncProtocolConstants.MaxChunkBytes);
        return new SyncMessage.Chunk(trackId, offset, bytes);
    }

    private static void WriteBool(MemoryStream ms, bool v) => ms.WriteByte(v ? (byte)1 : (byte)0);

    private static void WriteInt(MemoryStream ms, int v)
    {
        Span<byte> b = stackalloc byte[4];
        BinaryPrimitives.WriteInt32BigEndian(b, v);
        ms.Write(b);
    }

    private static void WriteLong(MemoryStream ms, long v)
    {
        Span<byte> b = stackalloc byte[8];
        BinaryPrimitives.WriteInt64BigEndian(b, v);
        ms.Write(b);
    }

    private static void WriteFloat(MemoryStream ms, float v) => WriteInt(ms, BitConverter.SingleToInt32Bits(v));

    private static void WriteBytes(MemoryStream ms, byte[] bytes)
    {
        WriteInt(ms, bytes.Length);
        ms.Write(bytes);
    }

    private static void WriteOptionalBytes(MemoryStream ms, byte[]? bytes)
    {
        WriteBool(ms, bytes != null);
        if (bytes != null) WriteBytes(ms, bytes);
    }

    private static void WriteString(MemoryStream ms, string s)
    {
        byte[] utf8 = Encoding.UTF8.GetBytes(s);
        if (utf8.Length > SyncProtocolConstants.MaxStringBytes)
            throw new SyncCodecException($"String exceeds MaxStringBytes: {utf8.Length}");
        WriteBytes(ms, utf8);
    }

    private static void WriteOptionalString(MemoryStream ms, string? s)
    {
        WriteBool(ms, s != null);
        if (s != null) WriteString(ms, s);
    }

    private static bool ReadBool(ReadOnlySpan<byte> p, ref int pos)
    {
        if (pos >= p.Length) throw new SyncCodecException("Truncated bool");
        byte b = p[pos++];
        return b switch
        {
            0 => false,
            1 => true,
            _ => throw new SyncCodecException($"Invalid bool byte: {b}")
        };
    }

    private static int ReadInt(ReadOnlySpan<byte> p, ref int pos)
    {
        if (pos + 4 > p.Length) throw new SyncCodecException("Truncated int");
        int v = BinaryPrimitives.ReadInt32BigEndian(p.Slice(pos, 4));
        pos += 4;
        return v;
    }

    private static long ReadLong(ReadOnlySpan<byte> p, ref int pos)
    {
        if (pos + 8 > p.Length) throw new SyncCodecException("Truncated long");
        long v = BinaryPrimitives.ReadInt64BigEndian(p.Slice(pos, 8));
        pos += 8;
        return v;
    }

    private static float ReadFloat(ReadOnlySpan<byte> p, ref int pos) => BitConverter.Int32BitsToSingle(ReadInt(p, ref pos));

    private static byte[] ReadBytes(ReadOnlySpan<byte> p, ref int pos, int maxLen)
    {
        int len = ReadInt(p, ref pos);
        if (len < 0 || len > maxLen || pos + len > p.Length)
            throw new SyncCodecException($"Invalid byte array length: {len}");
        byte[] result = p.Slice(pos, len).ToArray();
        pos += len;
        return result;
    }

    private static byte[]? ReadOptionalBytes(ReadOnlySpan<byte> p, ref int pos, int maxLen) =>
        ReadBool(p, ref pos) ? ReadBytes(p, ref pos, maxLen) : null;

    private static string ReadString(ReadOnlySpan<byte> p, ref int pos) =>
        Encoding.UTF8.GetString(ReadBytes(p, ref pos, SyncProtocolConstants.MaxStringBytes));

    private static string? ReadOptionalString(ReadOnlySpan<byte> p, ref int pos) =>
        ReadBool(p, ref pos) ? ReadString(p, ref pos) : null;
}

public static class SyncCrypto
{
    private static readonly byte[] HkdfInfo = Encoding.UTF8.GetBytes("voidplayer/sync/v1");
    public const int NonceBytes = 16;
    public const int KeyBytes = 32;
    public const int ClockTagBytes = 16;
    private const int ContentSampleBytes = 1024 * 1024;

    public sealed record SessionKeys(byte[] KeyHostToListener, byte[] KeyListenerToHost, byte[] KeyClock);

    public static ECDiffieHellman CreateEphemeralKeyPair() => ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);

    public static byte[] GenerateNonce() => RandomNumberGenerator.GetBytes(NonceBytes);

    public static byte[] ComputeCommitment(byte[] hostNonce, byte[] hostPubDer, byte[] listenerPubDer) =>
        HmacSha256(hostNonce, hostPubDer, listenerPubDer);

    public static bool VerifyCommitment(byte[] expected, byte[] hostNonce, byte[] hostPubDer, byte[] listenerPubDer) =>
        CryptographicOperations.FixedTimeEquals(expected, ComputeCommitment(hostNonce, hostPubDer, listenerPubDer));

    public static string ComputeNumericCode(byte[] listenerPubDer, byte[] hostPubDer, byte[] listenerNonce, byte[] hostNonce)
    {
        using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        sha.AppendData(listenerPubDer);
        sha.AppendData(hostPubDer);
        sha.AppendData(listenerNonce);
        sha.AppendData(hostNonce);
        byte[] hash = sha.GetHashAndReset();
        uint u32 = BinaryPrimitives.ReadUInt32BigEndian(hash.AsSpan(0, 4));
        return (u32 % 1_000_000u).ToString("D6");
    }

    public static SessionKeys DeriveSessionKeys(ECDiffieHellman localKey, byte[] peerPubDer, byte[] listenerNonce, byte[] hostNonce)
    {
        using var peer = ECDiffieHellman.Create();
        peer.ImportSubjectPublicKeyInfo(peerPubDer, out _);
        byte[] sharedSecret = localKey.DeriveRawSecretAgreement(peer.PublicKey);

        byte[] salt = new byte[listenerNonce.Length + hostNonce.Length];
        Buffer.BlockCopy(listenerNonce, 0, salt, 0, listenerNonce.Length);
        Buffer.BlockCopy(hostNonce, 0, salt, listenerNonce.Length, hostNonce.Length);

        byte[] okm = HKDF.DeriveKey(HashAlgorithmName.SHA256, sharedSecret, KeyBytes * 3, salt, HkdfInfo);
        return new SessionKeys(
            okm.AsSpan(0, KeyBytes).ToArray(),
            okm.AsSpan(KeyBytes, KeyBytes).ToArray(),
            okm.AsSpan(KeyBytes * 2, KeyBytes).ToArray());
    }

    public static byte[] HmacSha256(byte[] key, params byte[][] parts)
    {
        using var hmac = new HMACSHA256(key);
        foreach (byte[] part in parts)
            hmac.TransformBlock(part, 0, part.Length, null, 0);
        hmac.TransformFinalBlock([], 0, 0);
        return hmac.Hash!;
    }

    public static byte[] SignClockPacket(byte[] keyClock, byte[] body) =>
        HmacSha256(keyClock, body).AsSpan(0, ClockTagBytes).ToArray();

    public static bool VerifyClockPacket(byte[] keyClock, byte[] body, byte[] tag) =>
        tag.Length == ClockTagBytes && CryptographicOperations.FixedTimeEquals(SignClockPacket(keyClock, body), tag);

    public static string ComputeContentKey(string filePath)
    {
        using var fs = new FileStream(filePath, FileMode.Open, FileAccess.Read, FileShare.Read);
        long size = fs.Length;
        using var sha = IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        Span<byte> sizeBuf = stackalloc byte[8];
        BinaryPrimitives.WriteInt64BigEndian(sizeBuf, size);
        sha.AppendData(sizeBuf);

        int headLen = (int)Math.Min(size, ContentSampleBytes);
        byte[] buf = new byte[headLen];
        fs.ReadExactly(buf);
        sha.AppendData(buf);

        if (size > ContentSampleBytes)
        {
            int tailLen = (int)Math.Min(size - ContentSampleBytes, ContentSampleBytes);
            fs.Seek(size - tailLen, SeekOrigin.Begin);
            byte[] tail = new byte[tailLen];
            fs.ReadExactly(tail);
            sha.AppendData(tail);
        }
        return Convert.ToHexStringLower(sha.GetHashAndReset());
    }
}

public sealed class SyncFrameCipher(byte[] key, byte directionByte)
{
    public const byte DirHostToListener = 0x01;
    public const byte DirListenerToHost = 0x02;

    private readonly byte[] _key = key.ToArray();
    private long _nextCounter;

    public byte[] Encrypt(byte[] plaintext, byte[]? aad = null)
    {
        if (_nextCounter == long.MaxValue)
            throw new InvalidOperationException("SyncFrameCipher nonce counter exhausted");
        long counter = _nextCounter++;
        byte[] nonce = BuildNonce(directionByte, counter);
        byte[] ciphertext = new byte[plaintext.Length];
        byte[] tag = new byte[16];
        using var gcm = new AesGcm(_key, 16);
        gcm.Encrypt(nonce, plaintext, ciphertext, tag, aad);

        byte[] outBytes = new byte[8 + ciphertext.Length + 16];
        BinaryPrimitives.WriteInt64BigEndian(outBytes.AsSpan(0, 8), counter);
        Buffer.BlockCopy(ciphertext, 0, outBytes, 8, ciphertext.Length);
        Buffer.BlockCopy(tag, 0, outBytes, 8 + ciphertext.Length, 16);
        return outBytes;
    }

    public byte[] Decrypt(byte[] framedCiphertext, byte[]? aad = null)
    {
        if (framedCiphertext.Length < 24)
            throw new CryptographicException("Encrypted frame too short");
        long counter = BinaryPrimitives.ReadInt64BigEndian(framedCiphertext.AsSpan(0, 8));
        if (counter < _nextCounter)
            throw new CryptographicException($"Replayed frame counter: {counter} < {_nextCounter}");
        _nextCounter = counter + 1;

        int cipherLen = framedCiphertext.Length - 24;
        byte[] nonce = BuildNonce(directionByte, counter);
        byte[] plaintext = new byte[cipherLen];
        using var gcm = new AesGcm(_key, 16);
        gcm.Decrypt(
            nonce,
            framedCiphertext.AsSpan(8, cipherLen),
            framedCiphertext.AsSpan(8 + cipherLen, 16),
            plaintext,
            aad);
        return plaintext;
    }

    private static byte[] BuildNonce(byte dir, long counter)
    {
        byte[] nonce = new byte[12];
        nonce[0] = dir;
        BinaryPrimitives.WriteInt64BigEndian(nonce.AsSpan(4, 8), counter);
        return nonce;
    }
}

public enum ClockQuality { Good, Fair, Poor }

public readonly record struct ClockSample(long T1LocalSendNanos, long T2HostRecvNanos, long T3HostSendNanos, long T4LocalRecvNanos)
{
    public long RttNanos => (T4LocalRecvNanos - T1LocalSendNanos) - (T3HostSendNanos - T2HostRecvNanos);
    public long OffsetNanos => ((T2HostRecvNanos - T1LocalSendNanos) + (T3HostSendNanos - T4LocalRecvNanos)) / 2L;
    public long MidpointLocalNanos => T1LocalSendNanos + (T4LocalRecvNanos - T1LocalSendNanos) / 2L;
}

public sealed class ClockSync
{
    public const int BurstSize = 16;
    public const int BurstKeep = 4;
    public const long WindowNanos = 60_000_000_000L;
    public const long RttFilterSlackNanos = 3_000_000L;
    public const double MaxDriftPerNano = 500e-6;

    private readonly Queue<ClockSample> _samples = new();
    private int _burstCollected;
    private long _anchorLocalNanos;
    private double _offsetNanosAtAnchor;
    private double _driftPerNano;
    private double _jitterMs = double.PositiveInfinity;
    private bool _hasEstimate;

    public bool IsSynced => _hasEstimate;
    public double LastJitterMs => double.IsFinite(_jitterMs) ? _jitterMs : 999.0;
    public ClockQuality Quality => !_hasEstimate ? ClockQuality.Poor : _jitterMs < 5.0 ? ClockQuality.Good : _jitterMs < 15.0 ? ClockQuality.Fair : ClockQuality.Poor;

    public void Record(ClockSample sample)
    {
        if (sample.RttNanos < 0) return;
        long cutoff = sample.MidpointLocalNanos - WindowNanos;
        while (_samples.Count > 0 && _samples.Peek().MidpointLocalNanos < cutoff)
            _samples.Dequeue();
        _samples.Enqueue(sample);
        _burstCollected++;
        Recompute();
    }

    public long HostTimeNanos(long localNowNanos)
    {
        if (!_hasEstimate) return localNowNanos;
        double dt = localNowNanos - _anchorLocalNanos;
        return localNowNanos + (long)(_offsetNanosAtAnchor + _driftPerNano * dt);
    }

    private void Recompute()
    {
        if (_samples.Count == 0) return;
        if (_burstCollected <= BurstSize)
        {
            var best = _samples.OrderBy(s => s.RttNanos).Take(Math.Min(BurstKeep, _samples.Count)).ToList();
            _anchorLocalNanos = best[^1].MidpointLocalNanos;
            _offsetNanosAtAnchor = Median(best.Select(s => (double)s.OffsetNanos).ToList());
            _driftPerNano = 0.0;
            _jitterMs = StdDev(best.Select(s => s.RttNanos / 1e6).ToList());
            _hasEstimate = true;
            return;
        }

        long minRtt = _samples.Min(s => s.RttNanos);
        var filtered = _samples.Where(s => s.RttNanos <= minRtt + RttFilterSlackNanos).ToList();
        var working = filtered.Count >= 3 ? filtered : _samples.OrderBy(s => s.RttNanos).Take(Math.Min(4, _samples.Count)).ToList();

        long t0 = working[0].MidpointLocalNanos;
        double meanX = working.Average(s => (double)(s.MidpointLocalNanos - t0));
        double meanY = working.Average(s => (double)s.OffsetNanos);
        double num = 0.0, den = 0.0;
        foreach (var s in working)
        {
            double dx = (s.MidpointLocalNanos - t0) - meanX;
            double dy = s.OffsetNanos - meanY;
            num += dx * dy;
            den += dx * dx;
        }

        double slope = den > 1e12 ? Math.Clamp(num / den, -MaxDriftPerNano, MaxDriftPerNano) : 0.0;
        _anchorLocalNanos = t0;
        _offsetNanosAtAnchor = meanY - slope * meanX;
        _driftPerNano = slope;
        _jitterMs = StdDev(working.Select(s => s.RttNanos / 1e6).ToList());
        _hasEstimate = true;
    }

    private static double Median(List<double> values)
    {
        values.Sort();
        int mid = values.Count / 2;
        return values.Count % 2 == 1 ? values[mid] : (values[mid - 1] + values[mid]) / 2.0;
    }

    private static double StdDev(List<double> values)
    {
        if (values.Count <= 1) return 0.0;
        double mean = values.Average();
        return Math.Sqrt(values.Sum(v => (v - mean) * (v - mean)) / values.Count);
    }
}

public sealed record PlaybackTimeline(long TrackId, bool IsPlaying, long AnchorHostNanos, long AnchorPositionMs, float Rate = 1.0f)
{
    public long PositionAt(long hostNanos)
    {
        if (!IsPlaying) return AnchorPositionMs;
        double deltaMs = (hostNanos - AnchorHostNanos) / 1_000_000.0;
        return Math.Max(0L, (long)(AnchorPositionMs + deltaMs * Rate));
    }
}

public abstract record SyncCorrection
{
    public sealed record Hold : SyncCorrection;
    public sealed record Nudge(float Factor, double ErrorMs) : SyncCorrection;
    public sealed record HardSeek(long TargetMs, double ErrorMs) : SyncCorrection;
}

public sealed class SyncController
{
    public const double HardSeekThresholdMs = 120.0;
    public const double NudgeEnterThresholdMs = 15.0;
    public const double NudgeExitThresholdMs = 8.0;
    public const double MaxNudge = 0.02;
    public const long SeekLeadMs = 150L;
    public const long MaxSeekLeadMs = 1_000L;
    public const long SeekCooldownNanos = 1_000_000_000L;
    public const int MedianWindow = 4;

    private readonly Queue<double> _errorWindow = new();
    private long _lastSeekAtLocalNanos = long.MinValue / 2;
    private bool _nudging;
    private long _seekLeadMs = SeekLeadMs;
    private bool _checkSeek;
    public float CurrentFactor { get; private set; } = 1.0f;

    public SyncCorrection Evaluate(PlaybackTimeline timeline, long hostNowNanos, long localNowNanos, long actualOutputPositionMs, int outputDelayMs = 0)
    {
        if (!timeline.IsPlaying)
        {
            _nudging = false;
            CurrentFactor = 1.0f;
            _errorWindow.Clear();
            return new SyncCorrection.Hold();
        }
        if (localNowNanos - _lastSeekAtLocalNanos < SeekCooldownNanos)
            return new SyncCorrection.Hold();

        long targetMs = timeline.PositionAt(hostNowNanos) + outputDelayMs;
        long rawError = actualOutputPositionMs - targetMs;
        // Seek time differs per device. A fixed lead can miss by more than the threshold and seek forever.
        if (_checkSeek && Math.Abs(rawError) <= MaxSeekLeadMs)
            _seekLeadMs = Math.Clamp(_seekLeadMs - rawError, 0L, MaxSeekLeadMs);
        _checkSeek = false;
        _errorWindow.Enqueue(rawError);
        while (_errorWindow.Count > MedianWindow) _errorWindow.Dequeue();

        var sorted = _errorWindow.OrderBy(v => v).ToList();
        int mid = sorted.Count / 2;
        double error = sorted.Count % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2.0;
        double absError = Math.Abs(error);

        if (absError > HardSeekThresholdMs)
        {
            _lastSeekAtLocalNanos = localNowNanos;
            _errorWindow.Clear();
            _nudging = false;
            CurrentFactor = 1.0f;
            _checkSeek = true;
            return new SyncCorrection.HardSeek(Math.Max(0L, targetMs + _seekLeadMs), error);
        }

        bool enterNudge = absError > NudgeEnterThresholdMs;
        bool exitNudge = _nudging && absError <= NudgeExitThresholdMs;
        if (enterNudge || (_nudging && !exitNudge))
        {
            _nudging = true;
            double adj = Math.Clamp(error / 2000.0, -MaxNudge, MaxNudge);
            CurrentFactor = (float)(1.0 - adj);
            return new SyncCorrection.Nudge(CurrentFactor, error);
        }

        _nudging = false;
        CurrentFactor = 1.0f;
        return new SyncCorrection.Hold();
    }

    public void Reset()
    {
        _errorWindow.Clear();
        _lastSeekAtLocalNanos = long.MinValue / 2;
        _nudging = false;
        _checkSeek = false;
        CurrentFactor = 1.0f;
    }
}

public sealed class ChunkStore(string contentKey, long totalSizeBytes)
{
    private readonly List<(long Start, long End)> _ranges = [];
    private readonly object _lock = new();
    private long _nextRequestOffset;
    public string ContentKey { get; } = contentKey;
    public long TotalSizeBytes { get; } = totalSizeBytes;

    /// <summary>The next part to ask the host for. Each part is returned once; null means all were asked for.</summary>
    public (long Offset, int Length)? NextRequest()
    {
        lock (_lock)
        {
            if (_nextRequestOffset >= TotalSizeBytes) return null;
            long offset = _nextRequestOffset;
            int length = (int)Math.Min(SyncProtocolConstants.MaxChunkBytes, TotalSizeBytes - offset);
            _nextRequestOffset += length;
            return (offset, length);
        }
    }

    public void MarkReceived(long offset, int length)
    {
        if (length <= 0 || offset < 0 || offset >= TotalSizeBytes) return;
        long end = Math.Min(offset + length - 1, TotalSizeBytes - 1);
        lock (_lock)
        {
            _ranges.Add((offset, end));
            _ranges.Sort((a, b) => a.Start.CompareTo(b.Start));
            for (int i = 0; i < _ranges.Count - 1;)
            {
                if (_ranges[i + 1].Start <= _ranges[i].End + 1)
                {
                    _ranges[i] = (_ranges[i].Start, Math.Max(_ranges[i].End, _ranges[i + 1].End));
                    _ranges.RemoveAt(i + 1);
                }
                else i++;
            }
        }
    }

    public long BytesHave() { lock (_lock) { return _ranges.Sum(r => r.End - r.Start + 1); } }
    public bool IsComplete() => BytesHave() >= TotalSizeBytes;

    public long ContiguousBytesFrom(long startOffset = 0)
    {
        lock (_lock)
        {
            long cursor = Math.Max(0, startOffset);
            foreach (var r in _ranges)
            {
                if (r.End < cursor) continue;
                if (r.Start > cursor) break;
                cursor = r.End + 1;
            }
            return Math.Max(0, cursor - Math.Max(0, startOffset));
        }
    }
}
