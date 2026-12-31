package com.gpsbt.transfer.net;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;

import com.gpsbt.transfer.state.LogBus;

import java.net.Inet4Address;

public final class NetworkTargets {

    private NetworkTargets() {
    }

    public static String defaultGateway(Context context) {
        try {
            ConnectivityManager manager = (ConnectivityManager)
                    context.getApplicationContext()
                            .getSystemService(Context.CONNECTIVITY_SERVICE);
            if (manager == null) {
                return "";
            }
            String wifi = gatewayOf(manager, wifiNetwork(manager));
            if (!wifi.isEmpty()) {
                return wifi;
            }
            return gatewayOf(manager, manager.getActiveNetwork());
        } catch (Exception e) {
            LogBus.get().log(LogBus.Level.WARN, "取网关地址失败：" + e);
        }
        return "";
    }

    private static Network wifiNetwork(ConnectivityManager manager) {
        Network[] networks = manager.getAllNetworks();
        if (networks == null) {
            return null;
        }
        for (Network network : networks) {
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (capabilities != null
                    && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                return network;
            }
        }
        return null;
    }

    private static String gatewayOf(ConnectivityManager manager, Network network) {
        if (network == null) {
            return "";
        }
        LinkProperties properties = manager.getLinkProperties(network);
        if (properties == null) {
            return "";
        }
        for (RouteInfo route : properties.getRoutes()) {
            if (route.isDefaultRoute() && route.getGateway() instanceof Inet4Address) {
                return route.getGateway().getHostAddress();
            }
        }
        return "";
    }
}
