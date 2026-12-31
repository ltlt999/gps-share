package com.gpsbt.transfer.ui.fragment;

import android.bluetooth.BluetoothDevice;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.GridLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.gpsbt.transfer.R;
import com.gpsbt.transfer.bt.BluetoothLinkManager;
import com.gpsbt.transfer.bt.ConnectionMode;
import com.gpsbt.transfer.link.Peer;
import com.gpsbt.transfer.link.Role;
import com.gpsbt.transfer.link.Transport;
import com.gpsbt.transfer.net.DiscoveryListener;
import com.gpsbt.transfer.net.HotspotAddresses;
import com.gpsbt.transfer.net.ServerTable;
import com.gpsbt.transfer.service.GpsOutputService;
import com.gpsbt.transfer.service.ReceiveService;
import com.gpsbt.transfer.state.LogBus;
import com.gpsbt.transfer.state.TransmitterState;
import com.gpsbt.transfer.ui.adapter.PairedDeviceAdapter;
import com.gpsbt.transfer.ui.adapter.PeerAdapter;
import com.gpsbt.transfer.ui.adapter.ServerAdapter;
import com.gpsbt.transfer.ui.view.PulseButtonView;
import com.gpsbt.transfer.ui.view.StatCardView;
import com.gpsbt.transfer.util.Formatters;
import com.gpsbt.transfer.util.LocationPermission;
import com.gpsbt.transfer.util.Prefs;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class HomeFragment extends Fragment
        implements TransmitterState.Listener, PairedDeviceAdapter.OnDeviceSelected,
        ServerAdapter.OnServerSelected {

    private TransmitterState state;
    private Prefs prefs;

    private PulseButtonView pulseButton;
    private TextView homeSubtitle;
    private TextView statusBadge;
    private TextView statusText;
    private MaterialButtonToggleGroup roleGroup;
    private TextView transportTitle;
    private MaterialButtonToggleGroup transportGroup;
    private TextView modeTitle;
    private MaterialButtonToggleGroup modeGroup;
    private TextView modeHint;
    private View serviceCard;
    private TextView serviceNameValue;
    private TextView uuidValue;
    private View devicePanel;
    private TextView deviceTitle;
    private RecyclerView deviceList;
    private TextView deviceEmpty;
    private Button refreshDevices;
    private View wifiCard;
    private TextView wifiAddressValue;
    private TextView wifiPortValue;
    private TextView wifiHint;
    private View peerPanel;
    private RecyclerView peerList;
    private TextView peerEmpty;
    private View mockCard;
    private View serverPanel;
    private RecyclerView serverList;
    private TextView serverEmpty;
    private View manualPanel;
    private TextInputEditText inputHost;
    private TextInputEditText inputPort;
    private GridLayout statsGrid;

    private static final long STALE_AFTER_MS = 5000L;

    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Runnable tickerTask = new Runnable() {
        @Override
        public void run() {
            refreshLiveCards();
            ticker.postDelayed(this, 1000L);
        }
    };

    private final List<BluetoothDevice> devices = new ArrayList<BluetoothDevice>();
    private final Map<String, StatCardView> cards = new LinkedHashMap<String, StatCardView>();
    private PairedDeviceAdapter deviceAdapter;
    private PeerAdapter peerAdapter;
    private ServerAdapter serverAdapter;
    private DiscoveryListener discoveryListener;
    private String selectedMac;
    private Boolean builtRole;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_home, container, false);
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        state = TransmitterState.get();
        prefs = Prefs.get(requireContext());
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        pulseButton = view.findViewById(R.id.pulse_button);
        homeSubtitle = view.findViewById(R.id.home_subtitle);
        statusBadge = view.findViewById(R.id.status_badge);
        statusText = view.findViewById(R.id.status_text);
        roleGroup = view.findViewById(R.id.role_group);
        transportTitle = view.findViewById(R.id.transport_title);
        transportGroup = view.findViewById(R.id.transport_group);
        modeTitle = view.findViewById(R.id.mode_title);
        modeGroup = view.findViewById(R.id.mode_group);
        modeHint = view.findViewById(R.id.mode_hint);
        serviceCard = view.findViewById(R.id.service_card);
        serviceNameValue = view.findViewById(R.id.service_name_value);
        uuidValue = view.findViewById(R.id.uuid_value);
        devicePanel = view.findViewById(R.id.device_panel);
        deviceTitle = view.findViewById(R.id.device_title);
        deviceList = view.findViewById(R.id.device_list);
        deviceEmpty = view.findViewById(R.id.device_empty);
        refreshDevices = view.findViewById(R.id.refresh_devices);
        wifiCard = view.findViewById(R.id.wifi_card);
        wifiAddressValue = view.findViewById(R.id.wifi_address_value);
        wifiPortValue = view.findViewById(R.id.wifi_port_value);
        wifiHint = view.findViewById(R.id.wifi_hint);
        peerPanel = view.findViewById(R.id.peer_panel);
        peerList = view.findViewById(R.id.peer_list);
        peerEmpty = view.findViewById(R.id.peer_empty);
        mockCard = view.findViewById(R.id.mock_card);
        serverPanel = view.findViewById(R.id.server_panel);
        serverList = view.findViewById(R.id.server_list);
        serverEmpty = view.findViewById(R.id.server_empty);
        manualPanel = view.findViewById(R.id.manual_panel);
        inputHost = view.findViewById(R.id.input_host);
        inputPort = view.findViewById(R.id.input_port);
        statsGrid = view.findViewById(R.id.stats_grid);

        builtRole = null;

        deviceAdapter = new PairedDeviceAdapter(devices, this);
        deviceList.setLayoutManager(new LinearLayoutManager(getContext()));
        deviceList.setAdapter(deviceAdapter);

        peerAdapter = new PeerAdapter();
        peerList.setLayoutManager(new LinearLayoutManager(getContext()));
        peerList.setAdapter(peerAdapter);

        serverAdapter = new ServerAdapter(this);
        serverList.setLayoutManager(new LinearLayoutManager(getContext()));
        serverList.setAdapter(serverAdapter);

        inputHost.setText(prefs.getLastServerHost());
        inputPort.setText(String.valueOf(prefs.getLastServerPort()));

        com.gpsbt.transfer.rx.MockLocationInjector.ensureRegistered(requireContext());

        syncTogglesFromPrefs();

        roleGroup.addOnButtonCheckedListener(
                new MaterialButtonToggleGroup.OnButtonCheckedListener() {
                    @Override
                    public void onButtonChecked(MaterialButtonToggleGroup group, int checkedId,
                                                boolean isChecked) {
                        if (!isChecked) {
                            return;
                        }
                        Role role = checkedId == R.id.role_receive
                                ? Role.RECEIVE : Role.SHARE;
                        if (prefs.getRole() == role) {
                            return;
                        }
                        prefs.setRole(role);
                        Context app = getContext() == null
                                ? null : getContext().getApplicationContext();
                        if (role == Role.RECEIVE) {
                            if (app != null && GpsOutputService.isRunning()) {
                                GpsOutputService.stop(app);
                            }
                            if (app != null) {
                                com.gpsbt.transfer.rx.MockLocationInjector.ensureRegistered(app);
                            }
                        } else if (app != null && ReceiveService.isRunning()) {
                            ReceiveService.stop(app);
                        }
                        selectedMac = role == Role.RECEIVE
                                ? prefs.getReceiveDeviceMac() : prefs.getLastDeviceMac();
                        deviceAdapter.setSelectedMac(selectedMac);
                        renderPanels();
                    }
                });

        transportGroup.addOnButtonCheckedListener(
                new MaterialButtonToggleGroup.OnButtonCheckedListener() {
                    @Override
                    public void onButtonChecked(MaterialButtonToggleGroup group, int checkedId,
                                                boolean isChecked) {
                        if (!isChecked) {
                            return;
                        }
                        Transport transport = checkedId == R.id.transport_wifi
                                ? Transport.WIFI : Transport.BLUETOOTH;
                        if (prefs.getTransport() != transport) {
                            prefs.setTransport(transport);
                            restartRunningService();
                        }
                        renderPanels();
                    }
                });

        modeGroup.addOnButtonCheckedListener(
                new MaterialButtonToggleGroup.OnButtonCheckedListener() {
                    @Override
                    public void onButtonChecked(MaterialButtonToggleGroup group, int checkedId,
                                                boolean isChecked) {
                        if (!isChecked) {
                            return;
                        }
                        ConnectionMode mode = checkedId == R.id.mode_client
                                ? ConnectionMode.CLIENT : ConnectionMode.SERVER;
                        state.setMode(mode);
                        if (prefs.getMode() != mode) {
                            prefs.setMode(mode);
                            restartRunningService();
                        }
                        renderPanels();
                    }
                });

        refreshDevices.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadDevices();
            }
        });

        pulseButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onPulseClicked();
            }
        });

        selectedMac = prefs.getRole() == Role.RECEIVE
                ? prefs.getReceiveDeviceMac() : prefs.getLastDeviceMac();
        loadDevices();
    }

    @Override
    public void onStart() {
        super.onStart();
        state.addListener(this);
        render(state);
        ticker.postDelayed(tickerTask, 1000L);
    }

    @Override
    public void onStop() {
        state.removeListener(this);
        stopDiscoveryListener();
        ticker.removeCallbacks(tickerTask);
        super.onStop();
    }

    @Override
    public void onStateChanged(TransmitterState changed) {
        if (!isAdded()) {
            return;
        }
        render(changed);
    }

    @Override
    public void onSelected(BluetoothDevice device) {
        selectedMac = device.getAddress();
        if (prefs.getRole() == Role.RECEIVE) {
            prefs.setReceiveDeviceMac(selectedMac);
        } else {
            prefs.setLastDeviceMac(selectedMac);
        }
        deviceAdapter.setSelectedMac(selectedMac);
    }

    @Override
    public void onSelected(ServerTable.Server server) {
        inputHost.setText(server.host);
        inputPort.setText(String.valueOf(server.port));
        prefs.setLastServerHost(server.host);
        prefs.setLastServerPort(server.port);
    }

    private void onPulseClicked() {
        if (anyServiceRunning()) {
            stopAllServices();
            return;
        }
        if (prefs.getRole() == Role.RECEIVE) {
            onReceiveStart();
            return;
        }
        onShareStart();
    }

    private void syncTogglesFromPrefs() {
        roleGroup.check(prefs.getRole() == Role.RECEIVE
                ? R.id.role_receive : R.id.role_share);
        transportGroup.check(prefs.getTransport() == Transport.WIFI
                ? R.id.transport_wifi : R.id.transport_bluetooth);
        modeGroup.check(prefs.getMode() == ConnectionMode.CLIENT
                ? R.id.mode_client : R.id.mode_server);
    }

    private boolean anyServiceRunning() {
        return GpsOutputService.isRunning() || ReceiveService.isRunning();
    }

    private void restartRunningService() {
        Context app = getContext() == null ? null : getContext().getApplicationContext();
        if (app == null) {
            return;
        }
        if (GpsOutputService.isRunning()) {
            LogBus.get().log(LogBus.Level.INFO, "配置已改，按新设置重启发送端");
            GpsOutputService.start(app, prefs.getMode(), selectedMac);
        }
        if (ReceiveService.isRunning()) {
            LogBus.get().log(LogBus.Level.INFO, "配置已改，按新设置重启接收端");
            ReceiveService.start(app, prefs.getLastServerHost(), prefs.getLastServerPort());
        }
    }

    private void stopAllServices() {
        Context app = getContext() == null ? null : getContext().getApplicationContext();
        if (app == null) {
            return;
        }
        if (GpsOutputService.isRunning()) {
            GpsOutputService.stop(app);
        }
        if (ReceiveService.isRunning()) {
            ReceiveService.stop(app);
        }
    }

    private void onShareStart() {
        if (prefs.getTransport() == Transport.BLUETOOTH
                && prefs.getMode() == ConnectionMode.CLIENT
                && (selectedMac == null || selectedMac.isEmpty())) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.home_devices_title)
                    .setMessage(R.string.home_devices_empty)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        final Context app = requireContext().getApplicationContext();
        if (getActivity() instanceof HomeCallbacks) {
            ((HomeCallbacks) getActivity()).requestStartPermissions(new Runnable() {
                @Override
                public void run() {
                    GpsOutputService.start(app, prefs.getMode(), selectedMac);
                }
            }, true);
        }
    }

    private void onReceiveStart() {
        final Context app = requireContext().getApplicationContext();

        if (prefs.getTransport() == Transport.BLUETOOTH) {
            if (selectedMac == null || selectedMac.isEmpty()) {
                new MaterialAlertDialogBuilder(requireContext())
                        .setTitle(R.string.receive_bt_devices_title)
                        .setMessage(R.string.receive_device_required)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
                return;
            }
            prefs.setReceiveDeviceMac(selectedMac);
            if (getActivity() instanceof HomeCallbacks) {
                ((HomeCallbacks) getActivity()).requestStartPermissions(new Runnable() {
                    @Override
                    public void run() {
                        ReceiveService.start(app, "", prefs.getLastServerPort());
                    }
                }, true);
            }
            return;
        }

        String host = inputHost.getText() == null ? "" : inputHost.getText().toString().trim();
        if (host.isEmpty()) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.receive_manual_title)
                    .setMessage(R.string.receive_host_required)
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }
        final int port = portOf(inputPort, Prefs.DEFAULT_SERVER_PORT);
        prefs.setLastServerHost(host);
        prefs.setLastServerPort(port);
        inputPort.setText(String.valueOf(port));
        if (getActivity() instanceof HomeCallbacks) {
            ((HomeCallbacks) getActivity()).requestStartPermissions(new Runnable() {
                @Override
                public void run() {
                    ReceiveService.start(app, host, port);
                }
            }, false);
        }
    }

    private static int portOf(TextInputEditText field, int fallback) {
        if (field.getText() == null) {
            return fallback;
        }
        try {
            int value = Integer.parseInt(field.getText().toString().trim());
            return value < Prefs.MIN_PORT || value > Prefs.MAX_PORT ? fallback : value;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public interface HomeCallbacks {
        void requestStartPermissions(Runnable onGranted);

        void requestStartPermissions(Runnable onGranted, boolean needBluetooth);
    }

    private void loadDevices() {
        devices.clear();
        try {
            devices.addAll(BluetoothLinkManager.bondedDevices(requireContext()));
        } catch (SecurityException e) {
            deviceEmpty.setText(R.string.perm_bluetooth_rationale);
            deviceEmpty.setVisibility(View.VISIBLE);
            deviceAdapter.notifyDataSetChanged();
            return;
        }
        deviceEmpty.setVisibility(devices.isEmpty() ? View.VISIBLE : View.GONE);
        deviceAdapter.setSelectedMac(selectedMac);
        deviceAdapter.notifyDataSetChanged();
    }

    private void render(TransmitterState snapshot) {
        boolean running = snapshot.phase() == TransmitterState.Phase.RUNNING;
        TransmitterState.Bt bt = snapshot.bt();

        int statusTextRes;
        int statusColor = R.color.color_text_secondary;
        if (!running) {
            statusTextRes = R.string.state_idle;
        } else if (bt == TransmitterState.Bt.CONNECTED) {
            statusTextRes = R.string.state_connected;
            statusColor = R.color.color_primary;
        } else if (bt == TransmitterState.Bt.WAITING) {
            statusTextRes = R.string.state_waiting;
            statusColor = R.color.color_accent_blue;
        } else if (bt == TransmitterState.Bt.CONNECTING) {
            statusTextRes = R.string.state_connecting;
            statusColor = R.color.color_accent_blue;
        } else if (bt == TransmitterState.Bt.FAILED) {
            statusTextRes = R.string.state_failed;
            statusColor = R.color.color_error;
        } else if (bt == TransmitterState.Bt.DISCONNECTED) {
            statusTextRes = R.string.state_failed;
            statusColor = R.color.color_warning;
        } else {
            statusTextRes = R.string.state_idle;
        }
        statusBadge.setText(statusTextRes);
        statusBadge.setTextColor(getResources().getColorStateList(statusColor, null));
        String status = snapshot.statusText().isEmpty()
                ? getString(statusTextRes) : snapshot.statusText();
        if (prefs.getRole() == Role.SHARE
                && !LocationPermission.isPrecise(requireContext())) {
            status = status + "\n" + getString(R.string.home_location_approximate);
        }
        statusText.setText(status);
        boolean receiveRunning = ReceiveService.isRunning();
        pulseButton.setState(running || receiveRunning || GpsOutputService.isRunning()
                ? PulseButtonView.State.RUNNING : PulseButtonView.State.IDLE);

        int roleButton = prefs.getRole() == Role.RECEIVE ? R.id.role_receive : R.id.role_share;
        if (roleGroup.getCheckedButtonId() != roleButton) {
            roleGroup.check(roleButton);
        }

        int transportButton = prefs.getTransport() == Transport.WIFI
                ? R.id.transport_wifi : R.id.transport_bluetooth;
        if (transportGroup.getCheckedButtonId() != transportButton) {
            transportGroup.check(transportButton);
        }

        ConnectionMode mode = snapshot.mode() == TransmitterState.Mode.CLIENT
                ? ConnectionMode.CLIENT : ConnectionMode.SERVER;
        modeGroup.check(mode == ConnectionMode.CLIENT ? R.id.mode_client : R.id.mode_server);
        renderPanels();
        serviceNameValue.setText(prefs.getServiceName());
        uuidValue.setText(prefs.getUuid());

        TransmitterState.Fix fix = snapshot.fix();
        StatCardView fixCard = cards.get(StatsGridBuilder.KEY_FIX);
        if (!running || fix == null) {
            fixCard.setValue(getString(R.string.value_no_fix));
            fixCard.setAccent(getResources().getColor(R.color.color_text_secondary, null));
        } else if (fix.valid) {
            fixCard.setValue(getString(R.string.value_fixed));
            fixCard.setAccent(getResources().getColor(R.color.color_primary, null));
        } else {
            fixCard.setValue(getString(R.string.value_no_fix));
            fixCard.setAccent(getResources().getColor(R.color.color_warning, null));
        }

        String unknown = getString(R.string.value_unknown);
        set(StatsGridBuilder.KEY_SATELLITES, fix == null ? unknown
                : fix.satellitesUsed + " / " + fix.satellitesInView + " "
                        + getString(R.string.unit_satellites));
        set(StatsGridBuilder.KEY_LATITUDE, fix == null || !running ? unknown
                : Formatters.latitude(fix.latitude));
        set(StatsGridBuilder.KEY_LONGITUDE, fix == null || !running ? unknown
                : Formatters.longitude(fix.longitude));
        set(StatsGridBuilder.KEY_SPEED, fix == null || !running ? unknown
                : Formatters.speedKmh(fix.speedMps));
        set(StatsGridBuilder.KEY_BEARING, fix == null || !running ? unknown
                : Formatters.bearing(fix.bearingDeg));
        set(StatsGridBuilder.KEY_ALTITUDE, fix == null || !running ? unknown
                : Formatters.altitude(fix.altitudeM));
        set(StatsGridBuilder.KEY_ACCURACY,
                fix == null || !running || fix.accuracyM <= 0
                        || Float.isNaN(fix.accuracyM) ? unknown
                : getString(R.string.stat_accuracy_value,
                        String.format(Locale.US, "%.0f", fix.accuracyM)));
        set(StatsGridBuilder.KEY_SOURCE, sourceText(fix, running));
        set(StatsGridBuilder.KEY_LATENCY, latencyText(fix, running));
        set(StatsGridBuilder.KEY_SENTENCES,
                String.valueOf(running ? snapshot.stats().sentences : 0));
        set(StatsGridBuilder.KEY_BYTES, Formatters.bytes(
                running ? snapshot.stats().bytes : 0L));
        set(StatsGridBuilder.KEY_RATE, String.format(Locale.US, "%.1f %s",
                running ? snapshot.stats().rateHz : 0d,
                getString(prefs.getRole() == Role.RECEIVE
                        ? R.string.unit_rate_received : R.string.unit_rate)));
        set(StatsGridBuilder.KEY_UPTIME, uptimeText(snapshot));
        List<Peer> peers = snapshot.peers();
        set(StatsGridBuilder.KEY_DEVICE, peerListText(peers));
        peerAdapter.submit(peers);
        peerEmpty.setVisibility(peers.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private String peerListText(List<Peer> peers) {
        if (peers.isEmpty()) {
            return getString(R.string.value_unknown);
        }
        StringBuilder builder = new StringBuilder();
        for (Peer peer : peers) {
            if (builder.length() > 0) {
                builder.append('\n');
            }
            builder.append(peer.name);
        }
        return builder.toString();
    }

    private void set(String key, String value) {
        StatCardView card = cards.get(key);
        if (card != null) {
            card.setValue(value);
        }
    }

    private String sourceText(TransmitterState.Fix fix, boolean running) {
        if (fix == null || !running || fix.source == null || fix.source.isEmpty()) {
            return getString(R.string.value_unknown);
        }
        if ("NET".equals(fix.source)) {
            return getString(R.string.value_source_net);
        }
        if ("GPS".equals(fix.source)) {
            return getString(R.string.value_source_gps);
        }
        return getString(R.string.value_unknown);
    }

    private String latencyText(TransmitterState.Fix fix, boolean running) {
        if (fix == null || !running || !fix.valid) {
            return getString(R.string.value_unknown);
        }
        long sinceArrival = System.currentTimeMillis() - fix.fixAt;
        if (sinceArrival > STALE_AFTER_MS) {
            return getString(R.string.stat_latency_stale, staleDuration(sinceArrival));
        }
        long age = fix.ageMillis >= 0L ? fix.ageMillis : sinceArrival;
        return getString(R.string.stat_latency_value,
                String.format(Locale.US, "%.2f", age / 1000.0d));
    }

    private String staleDuration(long millis) {
        long seconds = millis / 1000L;
        if (seconds < 60L) {
            return getString(R.string.stat_duration_sec, seconds);
        }
        if (seconds < 3600L) {
            return getString(R.string.stat_duration_min, seconds / 60L);
        }
        return getString(R.string.stat_duration_hour, seconds / 3600L);
    }

    private void refreshLiveCards() {
        if (!isAdded()) {
            return;
        }
        boolean running = state.phase() == TransmitterState.Phase.RUNNING;
        set(StatsGridBuilder.KEY_LATENCY, latencyText(state.fix(), running));
        set(StatsGridBuilder.KEY_SENTENCES,
                String.valueOf(running ? state.stats().sentences : 0));
        set(StatsGridBuilder.KEY_BYTES, Formatters.bytes(
                running ? state.stats().bytes : 0L));
        set(StatsGridBuilder.KEY_RATE, String.format(Locale.US, "%.1f %s",
                running ? state.stats().rateHz : 0d,
                getString(prefs.getRole() == Role.RECEIVE
                        ? R.string.unit_rate_received : R.string.unit_rate)));
        set(StatsGridBuilder.KEY_UPTIME, uptimeText(state));
    }

    private void renderPanels() {
        boolean receive = prefs.getRole() == Role.RECEIVE;
        boolean wifi = prefs.getTransport() == Transport.WIFI;
        boolean client = prefs.getMode() == ConnectionMode.CLIENT;

        renderSubtitle(receive, wifi);
        ensureGridForRole(receive);

        transportTitle.setVisibility(View.VISIBLE);
        transportGroup.setVisibility(View.VISIBLE);

        boolean showMode = !receive && !wifi;
        modeTitle.setVisibility(showMode ? View.VISIBLE : View.GONE);
        modeGroup.setVisibility(showMode ? View.VISIBLE : View.GONE);
        modeHint.setVisibility(showMode ? View.VISIBLE : View.GONE);

        serviceCard.setVisibility(!receive && !wifi && !client ? View.VISIBLE : View.GONE);
        wifiCard.setVisibility(!receive && wifi ? View.VISIBLE : View.GONE);
        peerPanel.setVisibility(!receive && wifi ? View.VISIBLE : View.GONE);

        boolean showDevicePanel = !wifi && (receive || client);
        devicePanel.setVisibility(showDevicePanel ? View.VISIBLE : View.GONE);
        if (showDevicePanel) {
            deviceTitle.setText(receive
                    ? R.string.receive_bt_devices_title : R.string.home_devices_title);
        }

        mockCard.setVisibility(receive ? View.VISIBLE : View.GONE);
        serverPanel.setVisibility(receive && wifi ? View.VISIBLE : View.GONE);
        manualPanel.setVisibility(receive && wifi ? View.VISIBLE : View.GONE);

        if (receive && wifi) {
            startDiscoveryListener();
        } else {
            stopDiscoveryListener();
            if (!receive && wifi) {
                renderWifiCard();
            } else if (showMode) {
                modeHint.setText(client
                        ? R.string.home_mode_client_hint : R.string.home_mode_server_hint);
            }
        }
    }

    private void ensureGridForRole(boolean receive) {
        if (builtRole != null && builtRole.booleanValue() == receive) {
            return;
        }
        builtRole = Boolean.valueOf(receive);
        StatsGridBuilder.build(statsGrid, cards, receive);
    }

    private void renderSubtitle(boolean receive, boolean wifi) {
        int res;
        if (receive) {
            res = wifi ? R.string.home_subtitle_receive_wifi : R.string.home_subtitle_receive_bt;
        } else {
            res = wifi ? R.string.home_subtitle_share_wifi : R.string.home_subtitle_share_bt;
        }
        homeSubtitle.setText(res);
    }

    private String uptimeText(TransmitterState snapshot) {
        long startedAt = snapshot.stats().startedAt;
        if (snapshot.phase() != TransmitterState.Phase.RUNNING || startedAt <= 0) {
            return getString(R.string.value_unknown);
        }
        return Formatters.duration(System.currentTimeMillis() - startedAt);
    }

    private void startDiscoveryListener() {
        if (discoveryListener != null) {
            return;
        }
        discoveryListener = new DiscoveryListener(prefs.getDiscoveryPort(),
                new DiscoveryListener.Callback() {
                    @Override
                    public void onServers(List<ServerTable.Server> servers) {
                        List<String> hosts = new ArrayList<String>();
                        for (ServerTable.Server server : servers) {
                            hosts.add(server.host);
                        }
                        state.setDiscoveredHosts(hosts);

                        if (!isAdded()) {
                            return;
                        }
                        serverAdapter.submit(servers);
                        serverEmpty.setVisibility(servers.isEmpty() ? View.VISIBLE : View.GONE);
                    }
                });
        discoveryListener.start();
    }

    private void stopDiscoveryListener() {
        if (discoveryListener != null) {
            discoveryListener.stop();
            discoveryListener = null;
        }
        state.setDiscoveredHosts(null);
    }

    private void renderWifiCard() {
        wifiPortValue.setText(String.valueOf(prefs.getWifiPort()));
        HotspotAddresses.Candidate candidate =
                HotspotAddresses.pickLikelyHotspot(HotspotAddresses.localIpv4());
        if (candidate == null) {
            wifiAddressValue.setText(R.string.value_unknown);
            wifiHint.setText(R.string.home_wifi_no_hotspot);
        } else {
            wifiAddressValue.setText(candidate.ip);
            wifiHint.setText(R.string.home_wifi_hint);
        }
    }
}
