package cn.cqjszx.wenshu.scan.scanner;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Base64;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 通过 BLE NUS 搜索、连接扫码机并收发扫码事件。
 *
 * <p>所有状态变更都在主线程执行；GATT 和扫描回调先切回主线程，避免多线程同时读写
 * {@link BluetoothGatt} 的写队列和换行缓冲。
 */
@SuppressLint("MissingPermission")
public final class ScannerBleClient {

    private static final String TAG = "ScannerBleClient";
    private static final long SCAN_DURATION_MS = 4_000L;
    private static final long CONNECT_TIMEOUT_MS = 15_000L;
    private static final long DISCOVERY_FALLBACK_MS = 1_200L;
    private static final int MAX_INCOMING_BYTES = 64 * 1024;
    private static final UUID CCCD_UUID =
            UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    public enum State {
        DISCONNECTED,
        CONNECTING,
        READY
    }

    public interface Listener {
        void onScanFinished(List<DiscoveredScanner> scanners);

        void onConnectionStateChanged(State state, String name, String address);

        void onStatus(ScannerProtocol.Status status);

        void onEvent(ScannerProtocol.Event event);

        void onEventBatch(ScannerProtocol.Events events);

        void onError(String message);

        /** 扫码机同意进入取景模式，返回其 WiFi 热点信息。 */
        default void onPreviewInfo(ScannerProtocol.Preview preview) {
        }

        /** 扫码机确认了新的扫码/取景画质模式。 */
        default void onModeChanged(ScannerProtocol.Mode mode) {
        }

        /** 扫码机确认了新的扫码/取景分辨率。 */
        default void onResolutionChanged(ScannerProtocol.ResolutionState state) {
        }

        /** 蓝牙实时画面开关状态。 */
        default void onBleViewState(ScannerProtocol.BleView state) {
        }

        /** 收到蓝牙实时画面的帧头。 */
        default void onBleViewFrameStart(ScannerProtocol.Frame frame) {
        }

        /** 收到一个画面分块，说明当前帧仍在传输。 */
        default void onBleViewFrameProgress() {
        }

        /** 收到一帧完整、校验通过的蓝牙实时画面。 */
        default void onBleViewFrame(ScannerProtocol.CompleteFrame frame) {
        }
    }

    public static final class DiscoveredScanner {
        public final BluetoothDevice device;
        public final String name;
        public final String address;
        public final int rssi;

        DiscoveredScanner(BluetoothDevice device, String name, String address, int rssi) {
            this.device = device;
            this.name = name;
            this.address = address;
            this.rssi = rssi;
        }

        public String displayName() {
            return name == null || name.isEmpty() ? address : name;
        }
    }

    private final Context context;
    private final BluetoothAdapter adapter;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, DiscoveredScanner> foundScanners = new LinkedHashMap<>();
    private final ArrayDeque<byte[]> pendingChunks = new ArrayDeque<>();
    private final byte[] incoming = new byte[MAX_INCOMING_BYTES];
    private final BleFrameAssembler frameAssembler = new BleFrameAssembler();
    private int incomingLength;
    private Listener listener;
    private BluetoothLeScanner scanner;
    private ScanCallback activeScanCallback;
    private int scanGeneration;
    private boolean scanning;
    private BluetoothGatt gatt;
    private State state = State.DISCONNECTED;
    private String deviceName = "";
    private String deviceAddress = "";
    private BluetoothGattCharacteristic rxCharacteristic;
    private BluetoothGattCharacteristic txCharacteristic;
    private int mtu = 23;
    private boolean servicesRequested;
    private boolean writeInProgress;
    private int writeStartFailures;

    private final Runnable scanTimeout = this::finishScanOnMain;
    private final Runnable connectTimeout = () -> {
        if (state == State.CONNECTING) {
            failConnection("连接扫码机超时");
        }
    };
    private final Runnable discoveryFallback = () -> {
        if (state == State.CONNECTING && !servicesRequested) {
            discoverServices(gatt);
        }
    };

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override
        public void onConnectionStateChange(BluetoothGatt callbackGatt, int status,
                                            int newState) {
            mainHandler.post(() -> handleConnectionState(callbackGatt, status, newState));
        }

        @Override
        public void onMtuChanged(BluetoothGatt callbackGatt, int newMtu, int status) {
            mainHandler.post(() -> handleMtuChanged(callbackGatt, newMtu, status));
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt callbackGatt, int status) {
            mainHandler.post(() -> handleServicesDiscovered(callbackGatt, status));
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt callbackGatt, BluetoothGattDescriptor descriptor,
                                      int status) {
            mainHandler.post(() -> handleDescriptorWrite(callbackGatt, descriptor, status));
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt callbackGatt,
                                          BluetoothGattCharacteristic characteristic,
                                          int status) {
            mainHandler.post(() -> handleCharacteristicWrite(callbackGatt, characteristic, status));
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt callbackGatt,
                                            BluetoothGattCharacteristic characteristic) {
            byte[] value = characteristic.getValue();
            byte[] copy = value == null ? new byte[0] : value.clone();
            mainHandler.post(() -> handleNotification(callbackGatt, copy));
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt callbackGatt,
                                            BluetoothGattCharacteristic characteristic,
                                            byte[] value) {
            byte[] copy = value == null ? new byte[0] : value.clone();
            mainHandler.post(() -> handleNotification(callbackGatt, copy));
        }
    };

    public ScannerBleClient(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        BluetoothManager manager = (BluetoothManager) context.getSystemService(
                Context.BLUETOOTH_SERVICE);
        adapter = manager == null ? null : manager.getAdapter();
    }

    public boolean isSupported() {
        return adapter != null;
    }

    public boolean isEnabled() {
        if (adapter == null) {
            return false;
        }
        try {
            return adapter.isEnabled();
        } catch (SecurityException e) {
            return false;
        }
    }

    public State getState() {
        return state;
    }

    public void scan() {
        runOnMain(this::startScanOnMain);
    }

    public void stopScan() {
        runOnMain(() -> stopScanOnMain(false));
    }

    public void connect(DiscoveredScanner scannerDevice) {
        runOnMain(() -> connectOnMain(scannerDevice));
    }

    /** 按已保存的 BLE 地址直接连接，不需要重新搜索。 */
    public void connect(String address, String name) {
        runOnMain(() -> connectAddressOnMain(address, name));
    }

    private void connectAddressOnMain(String address, String name) {
        if (adapter == null) {
            notifyError("这台设备不支持低功耗蓝牙");
            return;
        }
        if (address == null || address.trim().isEmpty()) {
            notifyError("还没有配对扫码机");
            return;
        }
        BluetoothDevice device;
        try {
            device = adapter.getRemoteDevice(address.trim());
        } catch (IllegalArgumentException e) {
            notifyError("扫码机地址无效");
            return;
        }
        connectOnMain(new DiscoveredScanner(device, name == null ? "" : name.trim(),
                address.trim(), 0));
    }

    public void disconnect() {
        runOnMain(this::disconnectOnMain);
    }

    public void sendCommand(String command) {
        runOnMain(() -> sendCommandOnMain(command));
    }

    public void close() {
        runOnMain(() -> {
            listener = null;
            stopScanOnMain(false);
            mainHandler.removeCallbacks(connectTimeout);
            mainHandler.removeCallbacks(discoveryFallback);
            closeGattQuietly();
            state = State.DISCONNECTED;
            mainHandler.removeCallbacksAndMessages(null);
        });
    }

    private void startScanOnMain() {
        if (adapter == null) {
            notifyError("这台设备不支持低功耗蓝牙");
            return;
        }
        if (scanning || state != State.DISCONNECTED) {
            return;
        }
        if (!isEnabled()) {
            notifyError("蓝牙未开启");
            return;
        }
        try {
            scanner = adapter.getBluetoothLeScanner();
        } catch (SecurityException e) {
            notifyError("缺少蓝牙权限");
            return;
        }
        if (scanner == null) {
            notifyError("无法启动蓝牙扫描");
            return;
        }

        foundScanners.clear();
        scanning = true;
        final int generation = ++scanGeneration;
        ScanCallback callback = new ScanCallback() {
            @Override
            public void onScanResult(int callbackType, ScanResult result) {
                mainHandler.post(() -> {
                    if (scanning && generation == scanGeneration) {
                        handleScanResult(result);
                    }
                });
            }

            @Override
            public void onBatchScanResults(List<ScanResult> results) {
                mainHandler.post(() -> {
                    if (!scanning || generation != scanGeneration) {
                        return;
                    }
                    for (ScanResult result : results) {
                        handleScanResult(result);
                    }
                });
            }

            @Override
            public void onScanFailed(int errorCode) {
                mainHandler.post(() -> {
                    if (scanning && generation == scanGeneration) {
                        scanning = false;
                        mainHandler.removeCallbacks(scanTimeout);
                        stopScanner();
                        notifyError("搜索扫码机失败（" + errorCode + "）");
                    }
                });
            }
        };
        activeScanCallback = callback;

        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                .setReportDelay(0L)
                .build();
        try {
            scanner.startScan(null, settings, callback);
        } catch (RuntimeException e) {
            scanning = false;
            activeScanCallback = null;
            notifyError("无法启动蓝牙扫描");
            return;
        }
        mainHandler.removeCallbacks(scanTimeout);
        mainHandler.postDelayed(scanTimeout, SCAN_DURATION_MS);
    }

    private void handleScanResult(ScanResult result) {
        if (result == null || result.getDevice() == null) {
            return;
        }
        BluetoothDevice device = result.getDevice();
        ScanRecord record = result.getScanRecord();
        String name = resolveName(record, device);
        if (!isWenshuScanner(name, record)) {
            return;
        }
        String address = device.getAddress();
        if (address == null) {
            return;
        }
        DiscoveredScanner previous = foundScanners.get(address);
        if ((name == null || name.isEmpty()) && previous != null) {
            name = previous.name;
        }
        if (name == null) {
            name = "";
        }
        foundScanners.put(address, new DiscoveredScanner(device, name, address, result.getRssi()));
    }

    private void finishScanOnMain() {
        if (!scanning) {
            return;
        }
        scanning = false;
        scanGeneration++;
        mainHandler.removeCallbacks(scanTimeout);
        stopScanner();
        activeScanCallback = null;

        List<DiscoveredScanner> results = new ArrayList<>(foundScanners.values());
        results.sort(Comparator.comparingInt((DiscoveredScanner item) -> item.rssi).reversed());
        foundScanners.clear();
        if (listener != null) {
            listener.onScanFinished(results);
        }
    }

    private void stopScanOnMain(boolean keepResults) {
        scanning = false;
        scanGeneration++;
        mainHandler.removeCallbacks(scanTimeout);
        stopScanner();
        activeScanCallback = null;
        if (!keepResults) {
            foundScanners.clear();
        }
    }

    private void stopScanner() {
        if (scanner == null || activeScanCallback == null) {
            return;
        }
        try {
            scanner.stopScan(activeScanCallback);
        } catch (RuntimeException ignored) {
            // 蓝牙在扫描过程中被关闭时，系统可能直接抛异常。
        }
        activeScanCallback = null;
    }

    private boolean isWenshuScanner(String name, ScanRecord record) {
        if (name != null && name.startsWith(ScannerProtocol.DEVICE_NAME_PREFIX)) {
            return true;
        }
        return record != null && containsServiceUuid(record);
    }

    private boolean containsServiceUuid(ScanRecord record) {
        List<ParcelUuid> uuids = record.getServiceUuids();
        if (uuids == null) {
            return false;
        }
        for (ParcelUuid uuid : uuids) {
            if (ScannerProtocol.NUS_SERVICE_UUID.equals(uuid.getUuid())) {
                return true;
            }
        }
        return false;
    }

    private String resolveName(ScanRecord record, BluetoothDevice device) {
        if (record != null) {
            String name = record.getDeviceName();
            if (name != null && !name.isEmpty()) {
                return name;
            }
        }
        try {
            return device.getName();
        } catch (SecurityException e) {
            return null;
        }
    }

    private void connectOnMain(DiscoveredScanner scannerDevice) {
        if (scannerDevice == null || scannerDevice.device == null) {
            return;
        }
        stopScanOnMain(false);
        mainHandler.removeCallbacks(connectTimeout);
        mainHandler.removeCallbacks(discoveryFallback);
        closeGattQuietly();

        deviceName = scannerDevice.displayName();
        deviceAddress = scannerDevice.address;
        state = State.CONNECTING;
        servicesRequested = false;
        writeInProgress = false;
        writeStartFailures = 0;
        pendingChunks.clear();
        incomingLength = 0;
        frameAssembler.reset();
        mtu = 23;
        notifyConnectionState();

        try {
            gatt = scannerDevice.device.connectGatt(context, false, gattCallback,
                    BluetoothDevice.TRANSPORT_LE);
        } catch (SecurityException | IllegalArgumentException e) {
            gatt = null;
            failConnection("连接扫码机失败");
            return;
        }
        if (gatt == null) {
            failConnection("连接扫码机失败");
            return;
        }
        mainHandler.postDelayed(connectTimeout, CONNECT_TIMEOUT_MS);
    }

    private void handleConnectionState(BluetoothGatt callbackGatt, int status, int newState) {
        if (callbackGatt != gatt) {
            return;
        }
        if (newState == BluetoothProfile.STATE_CONNECTED) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                failConnection("连接扫码机失败（" + status + "）");
                return;
            }
            mainHandler.removeCallbacks(discoveryFallback);
            servicesRequested = false;
            requestMtuAndDiscover(gatt);
            return;
        }
        if (newState == BluetoothProfile.STATE_DISCONNECTED) {
            State previous = state;
            mainHandler.removeCallbacks(connectTimeout);
            mainHandler.removeCallbacks(discoveryFallback);
            closeGattQuietly();
            state = State.DISCONNECTED;
            notifyConnectionState();
            if (previous == State.CONNECTING) {
                notifyError("连接扫码机失败");
            }
        }
    }

    private void requestMtuAndDiscover(BluetoothGatt currentGatt) {
        if (currentGatt == null || currentGatt != gatt || state != State.CONNECTING) {
            return;
        }
        boolean requested = false;
        try {
            // 扫码机同时承载摄像头和 WiFi，MTU 控制在 247 可减少蓝牙连接缓冲占用。
            requested = currentGatt.requestMtu(247);
        } catch (SecurityException e) {
            failConnection("连接扫码机失败");
            return;
        }
        if (!requested) {
            discoverServices(currentGatt);
            return;
        }
        mainHandler.removeCallbacks(discoveryFallback);
        mainHandler.postDelayed(discoveryFallback, DISCOVERY_FALLBACK_MS);
    }

    private void handleMtuChanged(BluetoothGatt callbackGatt, int newMtu, int status) {
        if (callbackGatt != gatt) {
            return;
        }
        mtu = status == BluetoothGatt.GATT_SUCCESS && newMtu >= 23 ? newMtu : 23;
        if (state == State.CONNECTING) {
            discoverServices(callbackGatt);
        }
    }

    private void discoverServices(BluetoothGatt currentGatt) {
        if (currentGatt == null || currentGatt != gatt || state != State.CONNECTING
                || servicesRequested) {
            return;
        }
        servicesRequested = true;
        mainHandler.removeCallbacks(discoveryFallback);
        try {
            if (!currentGatt.discoverServices()) {
                failConnection("连接扫码机失败");
            }
        } catch (SecurityException e) {
            failConnection("连接扫码机失败");
        }
    }

    private void handleServicesDiscovered(BluetoothGatt callbackGatt, int status) {
        if (callbackGatt != gatt || state != State.CONNECTING) {
            return;
        }
        if (status != BluetoothGatt.GATT_SUCCESS) {
            failConnection("读取扫码机服务失败（" + status + "）");
            return;
        }
        BluetoothGattService service = callbackGatt.getService(ScannerProtocol.NUS_SERVICE_UUID);
        if (service == null) {
            failConnection("扫码机没有提供扫码服务");
            return;
        }
        rxCharacteristic = service.getCharacteristic(ScannerProtocol.NUS_RX_UUID);
        txCharacteristic = service.getCharacteristic(ScannerProtocol.NUS_TX_UUID);
        if (rxCharacteristic == null || txCharacteristic == null) {
            failConnection("扫码机服务不完整");
            return;
        }
        BluetoothGattDescriptor descriptor = txCharacteristic.getDescriptor(CCCD_UUID);
        if (descriptor == null) {
            failConnection("扫码机未提供通知通道");
            return;
        }
        try {
            if (!callbackGatt.setCharacteristicNotification(txCharacteristic, true)) {
                failConnection("开启扫码机通知失败");
                return;
            }
            descriptor.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
            if (!callbackGatt.writeDescriptor(descriptor)) {
                failConnection("开启扫码机通知失败");
            }
        } catch (SecurityException e) {
            failConnection("连接扫码机失败");
        }
    }

    private void handleDescriptorWrite(BluetoothGatt callbackGatt,
                                       BluetoothGattDescriptor descriptor, int status) {
        if (callbackGatt != gatt || descriptor == null
                || !CCCD_UUID.equals(descriptor.getUuid()) || state != State.CONNECTING) {
            return;
        }
        if (status != BluetoothGatt.GATT_SUCCESS) {
            failConnection("开启扫码机通知失败（" + status + "）");
            return;
        }
        mainHandler.removeCallbacks(connectTimeout);
        mainHandler.removeCallbacks(discoveryFallback);
        state = State.READY;
        try {
            callbackGatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH);
        } catch (RuntimeException ignored) {
            // 部分系统不支持调整连接优先级，不影响后续连接。
        }
        notifyConnectionState();
        mainHandler.postDelayed(
                () -> sendCommandOnMain(ScannerProtocol.statusCommand()), 60L);
    }

    private void handleCharacteristicWrite(BluetoothGatt callbackGatt,
                                           BluetoothGattCharacteristic characteristic, int status) {
        if (callbackGatt != gatt || characteristic == null
                || !ScannerProtocol.NUS_RX_UUID.equals(characteristic.getUuid())) {
            return;
        }
        writeInProgress = false;
        if (status != BluetoothGatt.GATT_SUCCESS) {
            failConnection("向扫码机发送命令失败（" + status + "）");
            return;
        }
        writeStartFailures = 0;
        mainHandler.postDelayed(this::pumpWrites, 15L);
    }

    private void sendCommandOnMain(String command) {
        if (command == null || command.isEmpty() || state != State.READY) {
            return;
        }
        String line = command.endsWith("\n") ? command : command + "\n";
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        int chunkSize = Math.max(20, mtu - 3);
        for (int offset = 0; offset < bytes.length; offset += chunkSize) {
            int length = Math.min(chunkSize, bytes.length - offset);
            byte[] chunk = new byte[length];
            System.arraycopy(bytes, offset, chunk, 0, length);
            pendingChunks.add(chunk);
        }
        pumpWrites();
    }

    private void pumpWrites() {
        if (state != State.READY || writeInProgress || gatt == null
                || rxCharacteristic == null) {
            return;
        }
        byte[] chunk = pendingChunks.poll();
        if (chunk == null) {
            return;
        }
        try {
            rxCharacteristic.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            rxCharacteristic.setValue(chunk);
            writeInProgress = true;
            if (!gatt.writeCharacteristic(rxCharacteristic)) {
                writeInProgress = false;
                writeStartFailures++;
                if (writeStartFailures <= 2) {
                    pendingChunks.addFirst(chunk);
                    mainHandler.postDelayed(this::pumpWrites, 80L);
                    return;
                }
                pendingChunks.clear();
                failConnection("向扫码机发送命令失败");
                return;
            }
            writeStartFailures = 0;
        } catch (SecurityException e) {
            writeInProgress = false;
            failConnection("向扫码机发送命令失败");
        }
    }

    private void handleNotification(BluetoothGatt callbackGatt, byte[] data) {
        if (callbackGatt != gatt || state != State.READY || data == null || data.length == 0) {
            return;
        }
        if (incomingLength + data.length > incoming.length) {
            // 损坏的长行不能拖垮整个连接；丢弃半行，等下一次换行后重新同步。
            incomingLength = 0;
            Log.w(TAG, "drop oversized scanner line");
            return;
        }
        System.arraycopy(data, 0, incoming, incomingLength, data.length);
        incomingLength += data.length;

        int start = 0;
        for (int i = 0; i < incomingLength; i++) {
            if (incoming[i] != '\n') {
                continue;
            }
            String line = new String(incoming, start, i - start, StandardCharsets.UTF_8).trim();
            start = i + 1;
            if (!line.isEmpty()) {
                handleLine(line);
            }
        }
        if (start > 0) {
            System.arraycopy(incoming, start, incoming, 0, incomingLength - start);
            incomingLength -= start;
        }
    }

    private void handleLine(String line) {
        try {
            JSONObject object = ScannerProtocol.parseObject(line);
            String type = object.optString("type");
            if ("status".equals(type)) {
                ScannerProtocol.Status status = ScannerProtocol.parseStatus(object);
                if (listener != null) {
                    listener.onStatus(status);
                }
            } else if ("event".equals(type)) {
                ScannerProtocol.Event event = ScannerProtocol.parseEvent(object);
                if (listener != null) {
                    listener.onEvent(event);
                }
            } else if ("events".equals(type)) {
                ScannerProtocol.Events events = ScannerProtocol.parseEvents(object);
                if (listener != null) {
                    listener.onEventBatch(events);
                }
            } else if ("preview".equals(type)) {
                ScannerProtocol.Preview preview = ScannerProtocol.parsePreview(object);
                if (listener != null) {
                    listener.onPreviewInfo(preview);
                }
            } else if ("mode".equals(type)) {
                ScannerProtocol.Mode mode = ScannerProtocol.parseMode(object);
                if (listener != null) {
                    listener.onModeChanged(mode);
                }
            } else if ("res".equals(type)) {
                ScannerProtocol.ResolutionState state = ScannerProtocol.parseResolution(object);
                if (listener != null) {
                    listener.onResolutionChanged(state);
                }
            } else if ("bleview".equals(type)) {
                ScannerProtocol.BleView state = ScannerProtocol.parseBleView(object);
                if (listener != null) {
                    listener.onBleViewState(state);
                }
            } else if ("frame".equals(type)) {
                String legacyJpeg = object.optString("jpeg", "");
                if (!legacyJpeg.isEmpty()) {
                    // 兼容只支持单行 frame 的 3.4 固件。
                    byte[] jpeg;
                    try {
                        jpeg = Base64.decode(legacyJpeg, Base64.DEFAULT);
                    } catch (IllegalArgumentException error) {
                        jpeg = null;
                    }
                    if (jpeg != null && jpeg.length > 0 && listener != null) {
                        listener.onBleViewFrame(new ScannerProtocol.CompleteFrame(
                                object.optLong("seq", 0L), object.optInt("w", 0),
                                object.optInt("h", 0), object.optInt("q", 0), jpeg));
                    }
                } else {
                    ScannerProtocol.Frame header = ScannerProtocol.parseFrame(object);
                    frameAssembler.onFrame(header);
                    if (listener != null) {
                        listener.onBleViewFrameStart(header);
                    }
                }
            } else if ("chunk".equals(type)) {
                if (listener != null) {
                    listener.onBleViewFrameProgress();
                }
                ScannerProtocol.CompleteFrame frame =
                        frameAssembler.onChunk(ScannerProtocol.parseFrameChunk(object));
                if (frame != null && listener != null) {
                    listener.onBleViewFrame(frame);
                }
            } else if ("error".equals(type)) {
                notifyError(object.optString("message", "扫码机返回错误"));
            }
        } catch (JSONException e) {
            Log.w(TAG, "invalid scanner line", e);
        }
    }

    private void disconnectOnMain() {
        State previous = state;
        mainHandler.removeCallbacks(connectTimeout);
        mainHandler.removeCallbacks(discoveryFallback);
        closeGattQuietly();
        state = State.DISCONNECTED;
        if (previous != State.DISCONNECTED) {
            notifyConnectionState();
        }
    }

    private void failConnection(String message) {
        State previous = state;
        mainHandler.removeCallbacks(connectTimeout);
        mainHandler.removeCallbacks(discoveryFallback);
        closeGattQuietly();
        state = State.DISCONNECTED;
        if (previous != State.DISCONNECTED) {
            notifyConnectionState();
        }
        notifyError(message);
    }

    private void closeGattQuietly() {
        BluetoothGatt dyingGatt = gatt;
        gatt = null;
        if (dyingGatt != null) {
            try {
                dyingGatt.disconnect();
            } catch (RuntimeException ignored) {
                // 连接已经断开时，关闭阶段以清理资源为主。
            }
            try {
                dyingGatt.close();
            } catch (RuntimeException ignored) {
                // 同上，系统蓝牙服务异常时不允许阻塞切换设备。
            }
        }
        rxCharacteristic = null;
        txCharacteristic = null;
        servicesRequested = false;
        writeInProgress = false;
        writeStartFailures = 0;
        pendingChunks.clear();
        incomingLength = 0;
        frameAssembler.reset();
    }

    private void notifyConnectionState() {
        if (listener != null) {
            listener.onConnectionStateChanged(state, deviceName, deviceAddress);
        }
    }

    private void notifyError(String message) {
        if (listener != null) {
            listener.onError(message);
        }
    }

    private void runOnMain(Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            mainHandler.post(task);
        }
    }
}
