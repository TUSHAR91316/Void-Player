using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Runtime.InteropServices.Marshalling;
using System.Threading;
using System.Threading.Tasks;

namespace VoidPlayer.WinUI.Services;

/// <summary>
/// Captures Void Player's own audio output via Windows 10 2004+ WASAPI process loopback
/// (<c>AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK</c>) and feeds [SpectrumAnalyzer].
/// Captures only this process (no microphone access, no other apps).
/// </summary>
public sealed partial class ProcessLoopbackCapture : IDisposable
{
    private const int AudclntActivationTypeProcessLoopback = 1;
    private const int ProcessLoopbackModeIncludeTargetProcessTree = 0;
    private const uint AudclntStreamflagsLoopback = 0x00020000;
    private const uint AudclntStreamflagsAutoConvertPcm = 0x80000000;
    private const uint AudclntStreamflagsSrcDefaultQuality = 0x08000000;
    private const string VirtualAudioDeviceProcessLoopback = "VAD\\Process_Loopback";

    private readonly object _stateLock = new();
    private readonly SpectrumAnalyzer _analyzer = new();
    private readonly float[] _pcmScratch = new float[SpectrumAnalyzer.FftSize];
    private CancellationTokenSource? _cts;
    private Task? _worker;

    public event Action<float[]>? BandsUpdated;

    public void Start()
    {
        lock (_stateLock)
        {
            if (_worker != null && !_worker.IsCompleted) return;
            _cts?.Dispose();
            _cts = new CancellationTokenSource();
            var token = _cts.Token;
            _worker = Task.Run(() =>
            {
                try
                {
                    CaptureLoop(token);
                }
                finally
                {
                    lock (_stateLock)
                    {
                        _worker = null;
                    }
                }
            }, token);
        }
    }

    public void Stop()
    {
        CancellationTokenSource? cts;
        Task? worker;
        lock (_stateLock)
        {
            cts = _cts;
            worker = _worker;
            _cts = null;
            _worker = null;
        }

        bool exited = true;
        try
        {
            cts?.Cancel();
            if (worker != null)
            {
                exited = worker.Wait(500);
            }
        }
        catch { }
        finally
        {
            if (exited)
            {
                cts?.Dispose();
                _analyzer.Reset();
            }
        }
    }

    private void CaptureLoop(CancellationToken token)
    {
        int pid = Environment.ProcessId;
        var activation = new AUDIOCLIENT_ACTIVATION_PARAMS
        {
            ActivationType = AudclntActivationTypeProcessLoopback,
            ProcessLoopbackParams = new AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS
            {
                TargetProcessId = (uint)pid,
                ProcessLoopbackMode = ProcessLoopbackModeIncludeTargetProcessTree
            }
        };

        IntPtr pActivation = Marshal.AllocHGlobal(Marshal.SizeOf<AUDIOCLIENT_ACTIVATION_PARAMS>());
        try
        {
            Marshal.StructureToPtr(activation, pActivation, false);
            var propVariant = new PROPVARIANT
            {
                vt = 65, // VT_BLOB
                blobSize = (uint)Marshal.SizeOf<AUDIOCLIENT_ACTIVATION_PARAMS>(),
                pBlobData = pActivation
            };

            IntPtr pProp = Marshal.AllocHGlobal(Marshal.SizeOf<PROPVARIANT>());
            try
            {
                Marshal.StructureToPtr(propVariant, pProp, false);
                var iidAudioClient = new Guid("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2");
                var handler = new ActivateCompletionHandler();
                IntPtr activationOp = IntPtr.Zero;
                IAudioClient? audioClient = null;
                IAudioCaptureClient? captureClient = null;
                try
                {
                    int hr = ActivateAudioInterfaceAsync(VirtualAudioDeviceProcessLoopback, ref iidAudioClient, pProp, handler, out activationOp);
                    if (hr < 0) return;

                    if (!handler.Done.Wait(2000, token)) return;
                    if (handler.ActivateResult < 0 || handler.ActivatedInterface is not IAudioClient ac) return;
                    audioClient = ac;

                    // Capture at 44100 Hz stereo 16-bit PCM in 33 ms frames (30 fps).
                    var fmt = new WAVEFORMATEX
                    {
                        wFormatTag = 1, // PCM
                        nChannels = 2,
                        nSamplesPerSec = 44100,
                        wBitsPerSample = 16,
                        nBlockAlign = 4,
                        nAvgBytesPerSec = 44100 * 4,
                        cbSize = 0
                    };
                    IntPtr pFmt = Marshal.AllocHGlobal(Marshal.SizeOf<WAVEFORMATEX>());
                    try
                    {
                        Marshal.StructureToPtr(fmt, pFmt, false);
                        long bufferDuration = 1_000_000; // 100 ms in 100-ns units
                        uint streamFlags = AudclntStreamflagsLoopback | AudclntStreamflagsAutoConvertPcm | AudclntStreamflagsSrcDefaultQuality;
                        if (audioClient.Initialize(0, streamFlags, bufferDuration, 0, pFmt, IntPtr.Zero) < 0) return;

                        var iidCapture = new Guid("C8ADBD64-E71E-48a0-A4DE-185C395CD317");
                        if (audioClient.GetService(ref iidCapture, out object? captureObj) < 0 || captureObj is not IAudioCaptureClient cc) return;
                        captureClient = cc;

                        if (audioClient.Start() < 0) return;
                        try
                        {
                            while (!token.IsCancellationRequested)
                            {
                                Thread.Sleep(33);
                                while (!token.IsCancellationRequested &&
                                       captureClient.GetNextPacketSize(out uint packetFrames) >= 0 &&
                                       packetFrames > 0)
                                {
                                    if (captureClient.GetBuffer(out IntPtr dataPtr, out uint framesAvailable, out uint flags, out _, out _) < 0)
                                        break;
                                    try
                                    {
                                        int count = (int)Math.Min(framesAvailable, (uint)SpectrumAnalyzer.FftSize);
                                        bool silent = (flags & 0x2) != 0 || dataPtr == IntPtr.Zero;
                                        if (silent)
                                        {
                                            Array.Clear(_pcmScratch, 0, count);
                                        }
                                        else
                                        {
                                            for (int i = 0; i < count; i++)
                                            {
                                                short left = Marshal.ReadInt16(dataPtr, i * 4);
                                                short right = Marshal.ReadInt16(dataPtr, i * 4 + 2);
                                                _pcmScratch[i] = (left + right) / 65536f;
                                            }
                                        }
                                        float[] bands = _analyzer.Analyze(_pcmScratch.AsSpan(0, count), 44100, 1f / 30f);
                                        BandsUpdated?.Invoke((float[])bands.Clone());
                                    }
                                    finally
                                    {
                                        captureClient.ReleaseBuffer(framesAvailable);
                                    }
                                }
                            }
                        }
                        finally
                        {
                            audioClient.Stop();
                        }
                    }
                    finally
                    {
                        Marshal.FreeHGlobal(pFmt);
                    }
                }
                finally
                {
                    if (captureClient != null && Marshal.IsComObject(captureClient))
                        Marshal.ReleaseComObject(captureClient);
                    if (audioClient != null && Marshal.IsComObject(audioClient))
                        Marshal.ReleaseComObject(audioClient);
                    if (activationOp != IntPtr.Zero)
                        Marshal.Release(activationOp);
                }
            }
            finally
            {
                Marshal.FreeHGlobal(pProp);
            }
        }
        catch (OperationCanceledException) { }
        catch (Exception ex)
        {
            Debug.WriteLine($"ProcessLoopbackCapture error: {ex.Message}");
        }
        finally
        {
            Marshal.FreeHGlobal(pActivation);
        }
    }

    public void Dispose()
    {
        Stop();
        GC.SuppressFinalize(this);
    }

    [DllImport("Mmdevapi.dll", ExactSpelling = true, CharSet = CharSet.Unicode)]
    private static extern int ActivateAudioInterfaceAsync(
        string deviceInterfacePath,
        ref Guid riid,
        IntPtr activationParams,
        IActivateAudioInterfaceCompletionHandler completionHandler,
        out IntPtr activationOperation);

    [StructLayout(LayoutKind.Sequential)]
    private struct AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS
    {
        public uint TargetProcessId;
        public int ProcessLoopbackMode;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct AUDIOCLIENT_ACTIVATION_PARAMS
    {
        public int ActivationType;
        public AUDIOCLIENT_PROCESS_LOOPBACK_PARAMS ProcessLoopbackParams;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct PROPVARIANT
    {
        public ushort vt;
        public ushort wReserved1;
        public ushort wReserved2;
        public ushort wReserved3;
        public uint blobSize;
        public IntPtr pBlobData;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct WAVEFORMATEX
    {
        public ushort wFormatTag;
        public ushort nChannels;
        public uint nSamplesPerSec;
        public uint nAvgBytesPerSec;
        public ushort nBlockAlign;
        public ushort wBitsPerSample;
        public ushort cbSize;
    }

    [ComImport, Guid("41D949AB-9862-444A-80F6-C261334DA5EB"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IActivateAudioInterfaceCompletionHandler
    {
        void ActivateCompleted(IActivateAudioInterfaceAsyncOperation activateOperation);
    }

    [ComImport, Guid("72A22D78-CDE4-431D-B8CC-843A71199B6D"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IActivateAudioInterfaceAsyncOperation
    {
        void GetActivateResult(out int activateResult, [MarshalAs(UnmanagedType.IUnknown)] out object? activatedInterface);
    }

    [ComImport, Guid("1CB9AD4C-DBFA-4c32-B178-C2F568A703B2"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioClient
    {
        int Initialize(int shareMode, uint streamFlags, long hnsBufferDuration, long hnsPeriodicity, IntPtr pFormat, IntPtr audioSessionGuid);
        int GetBufferSize(out uint numBufferFrames);
        int GetStreamLatency(out long phnsLatency);
        int GetCurrentPadding(out uint numPaddingFrames);
        int IsFormatSupported(int shareMode, IntPtr pFormat, out IntPtr ppClosestMatch);
        int GetMixFormat(out IntPtr ppDeviceFormat);
        int GetDevicePeriod(out long phnsDefaultDevicePeriod, out long phnsMinimumDevicePeriod);
        int Start();
        int Stop();
        int Reset();
        int SetEventHandle(IntPtr eventHandle);
        int GetService(ref Guid riid, [MarshalAs(UnmanagedType.IUnknown)] out object? ppv);
    }

    [ComImport, Guid("C8ADBD64-E71E-48a0-A4DE-185C395CD317"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioCaptureClient
    {
        int GetBuffer(out IntPtr ppData, out uint pNumFramesToRead, out uint pdwFlags, out ulong pu64DevicePosition, out ulong pu64QpcPosition);
        int ReleaseBuffer(uint numFramesRead);
        int GetNextPacketSize(out uint pNumFramesInNextPacket);
    }

    private sealed class ActivateCompletionHandler : IActivateAudioInterfaceCompletionHandler
    {
        public ManualResetEventSlim Done { get; } = new(false);
        public int ActivateResult { get; private set; } = -1;
        public object? ActivatedInterface { get; private set; }

        public void ActivateCompleted(IActivateAudioInterfaceAsyncOperation activateOperation)
        {
            try
            {
                activateOperation.GetActivateResult(out int hr, out object? iface);
                ActivateResult = hr;
                ActivatedInterface = iface;
            }
            catch { }
            finally
            {
                Done.Set();
            }
        }
    }
}
