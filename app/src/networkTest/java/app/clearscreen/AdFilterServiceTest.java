package app.clearscreen;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.shadows.ShadowVpnService;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 34})
public class AdFilterServiceTest {
    @org.robolectric.annotation.Implements(android.os.ParcelFileDescriptor.class)
    public static class TestTunnel {
        boolean closed;
        @org.robolectric.annotation.Implementation protected void close(){closed=true;}
    }

    @Config(shadows=TestTunnel.class)
    @Test public void liveBypassKeepsWorkingTunnelOnFailureAndCommitsOnlyTheLatestSelection()throws Exception{
        Context context=RuntimeEnvironment.getApplication();
        FilterStore store=new FilterStore(context);
        store.setBypassedApps(java.util.Collections.singleton("example.old"));
        ServiceController<AdFilterService> controller=Robolectric.buildService(AdFilterService.class).create();
        AdFilterService filter=controller.get();
        android.os.ParcelFileDescriptor old=org.robolectric.shadow.api.Shadow.newInstanceOf(android.os.ParcelFileDescriptor.class);
        android.os.ParcelFileDescriptor next=org.robolectric.shadow.api.Shadow.newInstanceOf(android.os.ParcelFileDescriptor.class);
        java.util.List<String> results=new java.util.ArrayList<>();
        try{
            AdFilterService.active=filter;
            ReflectionHelpers.setField(filter,"tunnel",old);
            ReflectionHelpers.setField(filter,"ready",true);
            AdFilterService.saveBypassedApps(context,java.util.Collections.singleton("example.pending"),results::add);
            filter.applyPendingBypass(apps->{throw new java.io.IOException("test setup failure");});
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals(java.util.Collections.singleton("example.old"),store.bypassedApps());
            assertSame(old,ReflectionHelpers.getField(filter,"tunnel"));
            assertTrue(AdFilterService.running());
            assertTrue(results.get(0).contains("保留原名单"));
            AdFilterService.saveBypassedApps(context,store.bypassedApps(),results::add);
            filter.applyPendingBypass(apps->{throw new AssertionError("identical policy must not create a new VPN");});
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertFalse(store.message().contains("未能应用"));
            AdFilterService.saveBypassedApps(context,java.util.Collections.singleton("example.superseded"),results::add);
            AdFilterService.saveBypassedApps(context,java.util.Collections.singleton("example.final"),results::add);
            filter.applyPendingBypass(apps->{assertEquals(java.util.Collections.singleton("example.final"),apps);return next;});
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertEquals(java.util.Collections.singleton("example.final"),store.bypassedApps());
            assertSame(next,ReflectionHelpers.getField(filter,"tunnel"));
            TestTunnel oldTunnel=org.robolectric.shadow.api.Shadow.extract(old);
            assertTrue(oldTunnel.closed);
            assertEquals(4,results.size());
            assertTrue(results.get(3).contains("已生效"));
        }finally{
            controller.destroy();
        }
        AdFilterService.saveBypassedApps(context,java.util.Collections.emptySet(),results::add);
        shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(AdFilterService.running());
        assertTrue(store.bypassedApps().isEmpty());
        assertTrue(results.get(4).contains("下次开启"));
    }

    @Test public void actualBlockedQueriesRecordTheirOriginalSourceAndForgetItOnOptOut() {
        Context context=RuntimeEnvironment.getApplication();
        FilterStore store=new FilterStore(context);
        store.setKeepDomainDetails(true);
        ServiceController<AdFilterService> controller=Robolectric.buildService(AdFilterService.class).create();
        AdFilterService filter=controller.get();
        String both="both.example.com", custom="custom.example.com", builtin="builtin.example.com";
        try {
            AdFilterService.active=filter;
            ReflectionHelpers.setField(filter, "rules", new DomainRules(both,builtin));
            assertTrue(store.blockHost(both,false));
            assertTrue(store.blockHost(custom,false));
            blockedQuery(filter,both);
            blockedQuery(filter,custom);
            blockedQuery(filter,builtin);
            assertEquals(java.util.List.of(both,custom,builtin),store.recent());
            assertEquals("内置规则和自定义名单",store.recentReason(both));
            assertEquals("自定义名单",store.recentReason(custom));
            assertEquals("内置规则",store.recentReason(builtin));
            store.removeCustomHost(both);
            assertEquals("内置规则和自定义名单",store.recentReason(both));
            blockedQuery(filter,both);
            assertEquals(java.util.List.of(custom,builtin,both),store.recent());
            assertEquals("内置规则",store.recentReason(both));
            assertTrue(store.restoreHost(custom));
            assertTrue(store.customHost(custom));
            assertEquals("自定义名单",store.recentReason(custom));
            assertEquals(4, AdFilterService.blocked(context));
        } finally { controller.destroy(); }
        assertEquals("自定义名单",new FilterStore(context).recentReason(custom));
        assertEquals(4,store.blocked());
        AdFilterService.setKeepDomainDetails(context,false);
        assertTrue(store.recent().isEmpty());
        assertEquals("",store.recentReason(custom));
        assertFalse(context.getSharedPreferences("network-filter",Context.MODE_PRIVATE).contains("recent-reasons"));
        assertEquals(4,store.blocked());
    }

    @Test public void disabledHistoryAndLiveClearNeverResurrectWhenTheServiceStops() {
        Context context=RuntimeEnvironment.getApplication();
        FilterStore store=new FilterStore(context);
        ServiceController<AdFilterService> controller=Robolectric.buildService(AdFilterService.class).create();
        AdFilterService filter=controller.get();
        String host="test.example.com";
        try {
            AdFilterService.active=filter;
            ReflectionHelpers.setField(filter,"rules",new DomainRules(host));
            blockedQuery(filter,host);
            assertTrue(store.recent().isEmpty());
            AdFilterService.setKeepDomainDetails(context,true);
            for (int i=0;i<31;i++) {
                String user="ads"+i+".example.com";
                assertTrue(store.blockHost(user,false));
                blockedQuery(filter,user);
            }
            assertEquals(30,store.recent().size());
            assertEquals("",store.recentReason("ads0.example.com"));
            store.clearHistory();
            assertTrue(store.recent().isEmpty());
            blockedQuery(filter,host);
            assertEquals("内置规则",store.recentReason(host));
            AdFilterService.setKeepDomainDetails(context,false);
        } finally { controller.destroy(); }
        assertTrue(store.recent().isEmpty());
        assertEquals("",store.recentReason(host));
        assertEquals(33,store.blocked());
    }

    private void blockedQuery(AdFilterService filter,String host) {
        java.util.concurrent.atomic.AtomicReference<byte[]> result=new java.util.concurrent.atomic.AtomicReference<>();
        ReflectionHelpers.callInstanceMethod(filter,"resolve",
                ReflectionHelpers.ClassParameter.from(byte[].class,DnsWire.query(host,321)),
                ReflectionHelpers.ClassParameter.from(java.util.function.Consumer.class,
                        (java.util.function.Consumer<byte[]>)result::set));
        assertNotNull(host,result.get());
        assertEquals(3,result.get()[3]&15);
    }

    @org.robolectric.annotation.Implements(android.net.VpnService.class)
    public static class TestUnderlying extends ShadowVpnService {
        android.net.Network[] networks;
        @org.robolectric.annotation.Implementation
        protected boolean setUnderlyingNetworks(android.net.Network[] selected) {
            networks = selected;
            return true;
        }
    }

    @Config(shadows={TestTunnel.class,TestUnderlying.class})
    @Test public void networkLossPausesThenResumesVisibleStateAndRevocationCancelsStagedBypass() {
        Context context=RuntimeEnvironment.getApplication();
        FilterStore store=new FilterStore(context);
        ServiceController<AdFilterService> controller=Robolectric.buildService(AdFilterService.class).create();
        AdFilterService filter=controller.get();
        try {
            AdFilterService.active=filter;
            store.enabled(true);
            TestUnderlying platform=org.robolectric.shadow.api.Shadow.extract(filter);
            android.os.ParcelFileDescriptor fd=org.robolectric.shadow.api.Shadow.newInstanceOf(android.os.ParcelFileDescriptor.class);
            ReflectionHelpers.setField(filter,"tunnel",fd);
            ReflectionHelpers.setField(filter,"ready",true);
            android.net.ConnectivityManager.NetworkCallback callback=ReflectionHelpers.getField(filter,"networkCallback");
            android.net.Network wifi=org.robolectric.shadows.ShadowNetwork.newInstance(45);
            android.net.NetworkCapabilities caps=org.robolectric.shadows.ShadowNetworkCapabilities.newInstance();
            callback.onCapabilitiesChanged(wifi,caps);
            assertTrue(AdFilterService.running());
            callback.onLost(wifi);
            assertArrayEquals(new android.net.Network[0],platform.networks);
            assertFalse(AdFilterService.running());
            assertTrue(store.message().contains("30 秒"));
            callback.onCapabilitiesChanged(wifi,caps);
            assertFalse(store.message().contains("30 秒"));
            assertTrue(AdFilterService.running());
            assertArrayEquals(new android.net.Network[]{wifi},platform.networks);
            assertSame(fd,ReflectionHelpers.getField(filter,"tunnel"));
            java.util.List<String> result=new java.util.ArrayList<>();
            AdFilterService.saveBypassedApps(context,java.util.Set.of("example.pending"),result::add);
            filter.onRevoke();
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertFalse(AdFilterService.running());
            assertFalse(store.enabled());
            assertTrue(store.message().contains("撤销"));
            assertTrue(store.bypassedApps().isEmpty());
            assertEquals(1,result.size());
            callback.onLost(wifi);
            assertTrue(store.message().contains("撤销"));
        } finally { controller.destroy(); }
    }

    @Test public void revocationAfterVisibleStartStopsBeforeEnteringForeground() {
        new Store(RuntimeEnvironment.getApplication()).noteUpdateCheck(System.currentTimeMillis());
        ActivityController<MainActivity> activityController = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity activity = activityController.get();
        Context base = activity.getBaseContext();
        ReflectionHelpers.setField(ContextWrapper.class, activity, "mBase", new ContextWrapper(base) {
            @Override public ComponentName startForegroundService(Intent intent) {
                throw new AssertionError("VPN authorization can change before the service is dispatched");
            }
        });
        ServiceController<AdFilterService> serviceController = null;
        boolean paused = false;
        try {
            ShadowVpnService.setPrepareResult(null);
            activity.prepareFilter();
            Intent start = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
            assertNotNull(start);
            assertEquals(new ComponentName(activity, AdFilterService.class), start.getComponent());
            assertEquals("start", start.getAction());
            activityController.pause();
            paused = true;

            ShadowVpnService.setPrepareResult(new Intent("app.clearscreen.test.VPN_CONSENT"));
            serviceController = Robolectric.buildService(AdFilterService.class).create();
            AdFilterService filter = serviceController.get();
            assertEquals(Service.START_NOT_STICKY, filter.onStartCommand(start, 0, 1));
            assertTrue(shadowOf(filter).isStoppedBySelf());
            assertNull(shadowOf(filter).getLastForegroundNotification());
            assertFalse(AdFilterService.running());
            assertFalse(new FilterStore(activity).enabled());
            assertTrue(new FilterStore(activity).message().contains("请先确认系统 VPN 授权"));
        } finally {
            if (serviceController != null) serviceController.destroy();
            ReflectionHelpers.setField(ContextWrapper.class, activity, "mBase", base);
            if (!paused) activityController.pause();
            activityController.stop().destroy();
        }
    }
}
