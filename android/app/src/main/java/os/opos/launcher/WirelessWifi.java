package os.opos.launcher;

import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.util.List;

import javax.net.ssl.SSLSocket;

record WirelessWifi(Network network, List<LinkAddress> links) {
    @SuppressWarnings("deprecation")
    static WirelessWifi current(ConnectivityManager manager) {
        WirelessWifi selected = null;
        for (Network network : manager.getAllNetworks()) {
            LinkProperties properties = manager.getLinkProperties(network);
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (properties == null || caps == null
                    || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            List<LinkAddress> links = properties.getLinkAddresses();
            if (links.stream().noneMatch(link -> WirelessPairing.eligible(link.getAddress()))) continue;
            if (selected != null) return null;
            selected = new WirelessWifi(network, links);
        }
        return selected;
    }

    boolean allows(WirelessPairing.Peer peer) {
        return links.stream().anyMatch(link ->
                WirelessPairing.onLink(link.getAddress(), link.getPrefixLength(), peer.address()));
    }

    SSLSocket dial(WirelessSession session, WirelessPairing.Peer peer, WirelessTls.Identity identity,
            byte[] preface) throws IOException, GeneralSecurityException {
        if (!allows(peer)) throw new IOException();
        Socket raw = network.getSocketFactory().createSocket();
        session.attach(raw);
        raw.connect(new InetSocketAddress(peer.address(), peer.port()), 5000);
        raw.setSoTimeout(5000);
        if (preface != null) WirelessPairing.preface(raw.getOutputStream(), preface);
        SSLSocket tls = WirelessTls.connect(raw, peer, identity);
        session.attach(tls);
        tls.setSoTimeout(5000);
        return tls;
    }
}
