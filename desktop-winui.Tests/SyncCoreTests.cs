using System;
using System.IO;
using System.Security.Cryptography;
using VoidPlayer.WinUI.Services.Sync;
using Xunit;

namespace VoidPlayer.WinUI.Tests;

public class SyncCoreTests
{
    [Fact]
    public void CodecRoundTripsStateQueueAndChunkMessages()
    {
        var messages = new SyncMessage[]
        {
            new SyncMessage.Hello(SyncProtocolConstants.ProtoVersion, "2.8.0", "Win11 PC", "windows"),
            new SyncMessage.HelloAck(SyncProtocolConstants.ProtoVersion, "Living Room", true, "Track A"),
            new SyncMessage.State(42, true, 123_456_789_000L, 45_200L, 1.0f, 7L),
            new SyncMessage.Queue(3, [new SyncQueueEntry(1, "Song 1", "Artist 1", "Album 1", 180_000, "abc123")]),
            new SyncMessage.TrackOffer(1, "abc123", 12_345_678, "audio/flac", -4.5f),
            new SyncMessage.HaveTrack(1, HaveStatus.Partial, 131_072),
            new SyncMessage.ChunkRequest(1, 65_536, 65_536),
            new SyncMessage.Chunk(1, 0, [1, 2, 3, 4]),
            new SyncMessage.Ready(1, 3200),
            new SyncMessage.Report(-4.2f, 20, 6.8f),
            new SyncMessage.Bye("Leaving")
        };

        foreach (var msg in messages)
        {
            byte[] encoded = SyncCodec.EncodeFrame(msg);
            var decoded = SyncCodec.DecodeFrame(encoded);
            Assert.Equal(msg.Type, decoded.Type);
        }
    }

    [Fact]
    public void EcdhHandshakeDerivesMatchingKeysAndRejectsReplay()
    {
        using var listener = SyncCrypto.CreateEphemeralKeyPair();
        using var host = SyncCrypto.CreateEphemeralKeyPair();
        byte[] pkL = listener.ExportSubjectPublicKeyInfo();
        byte[] pkH = host.ExportSubjectPublicKeyInfo();
        byte[] nL = SyncCrypto.GenerateNonce();
        byte[] nH = SyncCrypto.GenerateNonce();

        byte[] commitment = SyncCrypto.ComputeCommitment(nH, pkH, pkL);
        Assert.True(SyncCrypto.VerifyCommitment(commitment, nH, pkH, pkL));
        Assert.False(SyncCrypto.VerifyCommitment(commitment, SyncCrypto.GenerateNonce(), pkH, pkL));

        string codeL = SyncCrypto.ComputeNumericCode(pkL, pkH, nL, nH);
        string codeH = SyncCrypto.ComputeNumericCode(pkL, pkH, nL, nH);
        Assert.Equal(6, codeL.Length);
        Assert.Equal(codeL, codeH);

        var kL = SyncCrypto.DeriveSessionKeys(listener, pkH, nL, nH);
        var kH = SyncCrypto.DeriveSessionKeys(host, pkL, nL, nH);
        Assert.Equal(kH.KeyHostToListener, kL.KeyHostToListener);
        Assert.Equal(kH.KeyListenerToHost, kL.KeyListenerToHost);
        Assert.Equal(kH.KeyClock, kL.KeyClock);

        var tx = new SyncFrameCipher(kH.KeyHostToListener, SyncFrameCipher.DirHostToListener);
        var rx = new SyncFrameCipher(kL.KeyHostToListener, SyncFrameCipher.DirHostToListener);
        byte[] frame = tx.Encrypt("hello windows sync"u8.ToArray());
        Assert.Equal("hello windows sync"u8.ToArray(), rx.Decrypt(frame));
        Assert.Throws<CryptographicException>(() => rx.Decrypt(frame));
    }

    [Fact]
    public void ClockSyncConvergesWithin2MsWithDriftAndSpikes()
    {
        var sync = new ClockSync();
        var rng = new Random(2026);
        long initialOffsetNs = 5_000_000_000L;
        double driftPpm = 50.0;
        long baseHalfRtt = 2_000_000L;
        long TrueOffset(long t) => initialOffsetNs + (long)(t * driftPpm * 1e-6);

        long localNs = 0;
        for (int i = 0; i < 56; i++)
        {
            localNs += i < 16 ? 30_000_000L : 500_000_000L;
            long spike = rng.NextDouble() < 0.2 ? rng.NextInt64(15_000_000L, 140_000_000L) : 0L;
            long t1 = localNs;
            long t2 = t1 + TrueOffset(t1) + baseHalfRtt + spike;
            long t3 = t2 + 100_000L;
            long t4 = t1 + 2 * baseHalfRtt + spike + 100_000L;
            sync.Record(new ClockSample(t1, t2, t3, t4));
        }

        double errMs = Math.Abs(sync.HostTimeNanos(localNs) - (localNs + TrueOffset(localNs))) / 1e6;
        Assert.True(sync.IsSynced);
        Assert.True(errMs < 2.0, $"Expected < 2 ms, got {errMs:F3} ms");
    }

    [Fact]
    public void SyncControllerAndChunkStoreBehaveAsSpecified()
    {
        var ctrl = new SyncController();
        var tl = new PlaybackTimeline(1, true, 0, 10_000);
        var seek = Assert.IsType<SyncCorrection.HardSeek>(ctrl.Evaluate(tl, 0, 1_000_000_000L, 10_200));
        Assert.Equal(10_150, seek.TargetMs);

        Assert.IsType<SyncCorrection.Hold>(ctrl.Evaluate(tl, 0, 1_500_000_000L, 10_500));
        var nudge = Assert.IsType<SyncCorrection.Nudge>(ctrl.Evaluate(tl, 0, 2_500_000_000L, 10_050));
        Assert.True(nudge.Factor < 1.0f && nudge.Factor >= 0.98f);

        var store = new ChunkStore("k", 200_000);
        store.MarkReceived(65_536, 65_536);
        store.MarkReceived(0, 65_536);
        Assert.False(store.IsComplete());
        store.MarkReceived(131_072, 68_928);
        Assert.True(store.IsComplete());
    }

    [Fact]
    public void StopsSeekingHoweverLongASeekTakesOnTheDevice()
    {
        foreach (long seekTime in new long[] { 0, 40, 400 })
        {
            var controller = new SyncController();
            var timeline = new PlaybackTimeline(1, true, 0, 0);
            long now = 0, offset = 5_000;
            int seeks = 0;
            for (int i = 0; i < 80; i++)
            {
                now += 250_000_000L;
                if (controller.Evaluate(timeline, now, now, now / 1_000_000 + offset) is not SyncCorrection.HardSeek seek) continue;
                offset = seek.TargetMs - now / 1_000_000 - seekTime;
                seeks++;
                now += 1_000_000_000L;
            }
            Assert.InRange(seeks, 1, 3);
            Assert.InRange(offset, -120, 120);
        }
    }

    [Fact]
    public void RejectsNonFiniteFloatsAndDoesNotAdvanceCounterOnForgedFrame()
    {
        byte[] nanPayload = SyncCodec.EncodePayload(new SyncMessage.State(1, true, 0, 0, float.NaN, 1));
        Assert.Throws<SyncCodecException>(() => SyncCodec.DecodePayload(SyncMessageType.State, nanPayload));

        byte[] key = Enumerable.Range(0, SyncCrypto.KeyBytes).Select(i => (byte)i).ToArray();
        var tx = new SyncFrameCipher(key, SyncFrameCipher.DirHostToListener);
        var rx = new SyncFrameCipher(key, SyncFrameCipher.DirHostToListener);
        byte[] valid = tx.Encrypt("ok"u8.ToArray());
        byte[] forged = valid.ToArray();
        forged[^1] ^= 0xFF;
        Assert.ThrowsAny<Exception>(() => rx.Decrypt(forged));
        Assert.Equal("ok"u8.ToArray(), rx.Decrypt(valid));
    }
}
