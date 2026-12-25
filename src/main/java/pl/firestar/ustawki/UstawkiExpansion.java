package pl.firestar.ustawki;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

final class UstawkiExpansion extends PlaceholderExpansion {
    private final Ustawki plugin;

    UstawkiExpansion(Ustawki plugin) { this.plugin = plugin; }

    @Override public String getIdentifier() { return "ustawki"; }
    @Override public String getAuthor() { return "firestar"; }
    @Override public String getVersion() { return "1.0.0"; }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer player, String params) {
        int t = plugin.timeLeft();
        return switch (params) {
            case "czas" -> String.valueOf(t);
            case "czas_format" -> String.format("%02d:%02d", t / 60, t % 60);
            case "gracze" -> String.valueOf(plugin.playersInside());
            case "status" -> plugin.isSearching() ? "teleportacja" : "odliczanie";
            default -> null;
        };
    }
}
