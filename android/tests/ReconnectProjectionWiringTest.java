package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ReconnectProjectionWiringTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", "");
        String band = between(source, "privatevoidrenderDeviceBand(booleanlinkConnected,",
                "privatevoidstyleDeviceBand()");
        if (!band.contains("booleanerrorState=offline||")
                || !band.contains("projection=awaitingReplugSnapshot&&!offline"
                        + "?DeviceLayoutPolicy.snapshotState(cableConnected,false,false,false,false)")
                || !band.contains("errorState,hasVisibleStreamingPcAnswer()")) {
            throw new AssertionError("The Fold band must use the offline projection after a failed replug poll");
        }
        String info = between(source, "privateStringinfoPcStatus(", "privatevoidsetInfoPcStatus(");
        String status = between(source, "privatevoidsetInfoPcStatus(", "privateStringinfoPairingStatus(");
        if (!status.contains("SettingsPcState.infoConnection(infoPcConnection,cableConnected,offline)")
                || !status.contains("infoPcStatus(status)")
                || !info.contains("caseUNAVAILABLE:returngetString(R.string.info_unavailable);")
                || !info.contains("caseCONNECTED:returngetString(R.string.info_pc_connected);")
                || !info.contains("default:returngetString(R.string.info_unknown);")) {
            throw new AssertionError("Info must distinguish an offline poll from checking and connected");
        }
        String poll = between(source, "privatevoidrefresh()", "privatestaticlongpollDelay(");
        String snapshot = between(source, "privatevoidshowSnapshot(JSONObjectdata,",
                "if(data.optBoolean(\"locked\"))");
        if (!poll.contains("reachable=false;showOffline(failure);schedule(phoneConnection.apiPollDelay(2000));")
                || !snapshot.contains("if(continuity==null){phoneStartupDetail=0;setOffline(false);awaitingReplugSnapshot=false;}")) {
            throw new AssertionError("Polling must continue and a fresh snapshot must clear the replug flag");
        }
        System.out.println("ReconnectProjectionWiringTest: OK");
    }

    private static String between(String source, String first, String next) {
        int start = source.indexOf(first);
        int end = source.indexOf(next, start + 1);
        if (start < 0 || end < 0) throw new AssertionError("Missing connection projection " + first);
        return source.substring(start, end);
    }
}
