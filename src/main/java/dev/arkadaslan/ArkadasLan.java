package dev.arkadaslan;

import java.io.IOException;
import java.net.*;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Mod(value = "arkadaslan", dist = Dist.DEDICATED_SERVER)
public final class ArkadasLan {
    private static final Logger LOG = LoggerFactory.getLogger("ArkadasLAN");

    private static final ModConfigSpec SPEC;
    private static final ModConfigSpec.BooleanValue UPNP;
    private static final ModConfigSpec.BooleanValue CHECK_PUBLIC_IP;
    private static final ModConfigSpec.IntValue MAX_VIEW;
    private static final ModConfigSpec.IntValue MAX_SIMULATION;
    private static final ModConfigSpec.ConfigValue<String> WEBHOOK;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        UPNP = builder.comment("Portu yönlendiricide otomatik aç (UPnP)").define("upnp", true);
        CHECK_PUBLIC_IP = builder.comment("Genel IP'yi api.ipify.org'dan öğren").define("genelIpKontrolu", true);
        MAX_VIEW = builder.comment("Görüş mesafesi üst sınırı. Düşük değer = daha az internet")
                .defineInRange("enFazlaGorusMesafesi", 8, 3, 32);
        MAX_SIMULATION = builder.comment("Simülasyon mesafesi üst sınırı")
                .defineInRange("enFazlaSimulasyonMesafesi", 6, 3, 32);
        WEBHOOK = builder.comment("İsteğe bağlı: adres bu Discord webhook'una gönderilir. Boşsa kapalı")
                .define("discordWebhook", "");
        SPEC = builder.build();
    }

    private ExecutorService worker;
    private volatile Upnp router;
    private volatile int mappedPort;
    private volatile List<String> addresses = List.of();
    private volatile String status = "Adres hâlâ aranıyor, birazdan tekrar dene.";

    public ArkadasLan(ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, SPEC);
        NeoForge.EVENT_BUS.addListener(this::onStarted);
        NeoForge.EVENT_BUS.addListener(this::onStopping);
        NeoForge.EVENT_BUS.addListener(this::onCommands);
    }

    private void onStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        var players = server.getPlayerList();
        players.setViewDistance(Math.min(players.getViewDistance(), MAX_VIEW.get()));
        players.setSimulationDistance(Math.min(players.getSimulationDistance(), MAX_SIMULATION.get()));

        if (!server.usesAuthentication() || !players.isUsingWhitelist()) {
            LOG.warn("Sunucu internete açılacak: server.properties içinde online-mode=true ve white-list=true önerilir.");
        }

        int port = server.getPort();
        boolean upnp = UPNP.get();
        boolean checkIp = CHECK_PUBLIC_IP.get();
        String webhook = WEBHOOK.get().trim();
        worker = Executors.newSingleThreadExecutor(task -> {
            Thread thread = new Thread(task, "ArkadasLAN");
            thread.setDaemon(true);
            return thread;
        });
        worker.execute(() -> connect(port, upnp, checkIp, webhook));
    }

    private void connect(int port, boolean upnp, boolean checkIp, String webhook) {
        String routerIp = "";
        boolean opened = false;
        if (upnp) {
            try {
                Upnp found = Upnp.discover();
                found.addMapping(port);
                router = found;
                mappedPort = port;
                opened = true;
                routerIp = found.externalIp();
            } catch (IOException e) {
                LOG.warn("Port otomatik açılamadı: {}", e.getMessage());
            }
        }

        String publicIp = checkIp ? fetchPublicIp() : "";
        String ip = publicIp.isEmpty() ? routerIp : publicIp;
        boolean cgnat = !routerIp.isEmpty()
                && (Upnp.isPrivate(routerIp) || (!publicIp.isEmpty() && !publicIp.equals(routerIp)));

        List<String> found = new ArrayList<>();
        if (!ip.isEmpty() && !Upnp.isPrivate(ip) && !cgnat) found.add(ip + ":" + port);
        String ipv6 = globalIpv6();
        if (!ipv6.isEmpty()) found.add("[" + ipv6 + "]:" + port);
        addresses = List.copyOf(found);

        if (cgnat) {
            status = "Operatörün CGNAT (ya da çift modem) kullanıyor: IPv4 ile dışarıdan bağlanılamaz. "
                    + "Operatörden gerçek IP iste veya IPv6 adresini dene.";
        } else if (!opened) {
            status = "Port otomatik açılmadı. Modemden TCP " + port + " portunu elle yönlendir.";
        } else {
            status = "Port açıldı.";
        }

        LOG.info(status);
        found.forEach(address -> LOG.info("Bağlantı adresi: {}", address));
        if (!webhook.isEmpty() && !found.isEmpty()) sendWebhook(webhook, String.join("  |  ", found));
    }

    private void onCommands(RegisterCommandsEvent event) {
        // IP adresi gizli bilgi sayılır; yalnızca operatörler görebilir.
        event.getDispatcher().register(Commands.literal("adres")
                .requires(source -> source.hasPermission(2))
                .executes(context -> {
                    var source = context.getSource();
                    source.sendSuccess(() -> Component.literal(status), false);
                    for (String address : addresses) {
                        source.sendSuccess(() -> Component.literal(address + "  (kopyalamak için tıkla)")
                                .withStyle(style -> style.withUnderlined(true).withClickEvent(
                                        new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, address))), false);
                    }
                    return 1;
                }));
    }

    private void onStopping(ServerStoppingEvent event) {
        if (worker == null) return;
        // Aynı iş parçacığında sıraya girer: açma işlemi bitmeden kapatma başlamaz.
        worker.execute(() -> {
            if (router == null) return;
            try {
                router.removeMapping(mappedPort);
            } catch (IOException e) {
                LOG.warn("Port kapatılamadı: {}", e.getMessage());
            }
            router = null;
        });
        worker.shutdown();
        try {
            if (!worker.awaitTermination(20, TimeUnit.SECONDS)) LOG.warn("Port kapatma zaman aşımına uğradı.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static HttpClient client() {
        return HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    }

    private static String fetchPublicIp() {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("https://api.ipify.org"))
                    .timeout(Duration.ofSeconds(5)).build();
            HttpResponse<String> response = client().send(request, HttpResponse.BodyHandlers.ofString());
            String body = response.body().trim();
            return response.statusCode() == 200 && body.matches("[0-9.]{7,15}") ? body : "";
        } catch (IOException e) {
            return "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        }
    }

    private static void sendWebhook(String url, String address) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(
                            "{\"content\":\"Sunucu açık: " + address + "\"}"))
                    .build();
            int code = client().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (code >= 300) LOG.warn("Discord mesajı gönderilemedi (HTTP {})", code);
        } catch (IOException | IllegalArgumentException e) {
            LOG.warn("Discord mesajı gönderilemedi.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String globalIpv6() {
        try {
            for (NetworkInterface nic : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nic.isUp() || nic.isLoopback() || nic.isVirtual()) continue;
                for (InetAddress address : Collections.list(nic.getInetAddresses())) {
                    // 2000::/3 genel IPv6 aralığıdır.
                    if (address instanceof Inet6Address && (address.getAddress()[0] & 0xE0) == 0x20) {
                        return address.getHostAddress().split("%")[0];
                    }
                }
            }
        } catch (SocketException ignored) {
            // IPv6 yoksa boş döner.
        }
        return "";
    }
}
