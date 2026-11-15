package br.com.brendler.tecnicoanalyzer;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Identificação de um IP da LAN, montada a partir do que o próprio equipamento anuncia.
 * Cada campo guarda o primeiro valor recebido; null = não informado. Thread-safe.
 */
final class DeviceInfo {
    private String mac, name, manufacturer, model;
    private final Set<String> sources = new LinkedHashSet<>();

    /** @param source "NetBIOS", "UPnP" ou "Bonjour"; registrada só se trouxe algum dado novo. */
    synchronized void add(String source, String mac, String name, String manufacturer, String model) {
        boolean used = false;
        String m = NetUtils.normalizeMac(mac);
        if (this.mac == null && m != null) { this.mac = m; used = true; }
        if (this.name == null && present(name) && !NetUtils.isGenericName(name)) { this.name = name.trim(); used = true; }
        if (this.manufacturer == null && present(manufacturer)) { this.manufacturer = manufacturer.trim(); used = true; }
        if (this.model == null && present(model)) { this.model = model.trim(); used = true; }
        if (used) sources.add(source);
    }

    synchronized String mac() { return mac; }
    synchronized String name() { return name; }
    synchronized String manufacturer() { return manufacturer; }
    synchronized String model() { return model; }
    synchronized boolean isEmpty() { return sources.isEmpty(); }
    synchronized String sources() { return String.join(", ", sources); }

    /** "Fabricante Modelo", sem repetir o fabricante se o modelo já o contém. */
    synchronized String product() {
        if (manufacturer == null) return model;
        if (model == null) return manufacturer;
        return model.toLowerCase(Locale.ROOT).contains(manufacturer.toLowerCase(Locale.ROOT)) ? model : manufacturer + " " + model;
    }

    private static boolean present(String v) { return v != null && !v.trim().isEmpty(); }
}
