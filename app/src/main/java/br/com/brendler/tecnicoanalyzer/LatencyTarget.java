package br.com.brendler.tecnicoanalyzer;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.List;

/** Strict family selection: a missing AAAA/gateway never falls back to IPv4. */
final class LatencyTarget {
    static boolean matches(InetAddress address, boolean ipv6) {
        return ipv6 ? address instanceof Inet6Address : address instanceof Inet4Address;
    }
    static InetAddress select(InetAddress[] addresses, boolean ipv6) {
        for(InetAddress address:addresses) if(matches(address,ipv6)) return address;
        return null;
    }
    static String format(InetAddress address,String iface) {
        String ip=address.getHostAddress();
        if(address instanceof Inet6Address && address.isLinkLocalAddress() && !ip.contains("%") && iface!=null && !iface.isBlank()) ip+="%"+iface;
        return ip;
    }
    static List<String> command(String ip,boolean ipv6) {
        return Arrays.asList(ipv6?"/system/bin/ping6":"/system/bin/ping","-n","-c","1","-W","1",ip);
    }
}
