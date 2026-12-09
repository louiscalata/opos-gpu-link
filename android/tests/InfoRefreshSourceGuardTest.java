package os.opos.launcher;

import java.nio.file.Files;
import java.nio.file.Path;

/** Source guard for Info paths in MainActivity, which the host runner does not compile. */
public final class InfoRefreshSourceGuardTest {
    public static void main(String[] args) throws Exception {
        String source = Files.readString(Path.of(
                "app/src/main/java/os/opos/launcher/MainActivity.java")).replaceAll("\\s+", "");
        check(source.contains("Map<String,String>models=infoModelLabels();")
                        && source.contains("newArrayList<>(models.keySet())")
                        && source.contains("models.values().toArray(newString[0])"),
                "Info must build model rows from the same pane and label mapping it compares");
        check(source.contains("for(Stringpane:groupedModelPanes()){")
                        && source.contains("labels.put(pane,modelLabel(pane,paneOf(snapshot,pane)));")
                        && source.contains("if(!models.equals(infoModelLabels())){")
                        && source.contains("rebuildInfo(dialog);scroll.post(()->scroll.scrollTo(0,scrollY));")
                        && source.contains("}else{modelRows.forEach((pane,setValue)->"
                                + "setValue.accept(infoModelReadiness(pane,paneOf(snapshot,pane))));}"),
                "Pane or label changes must rebuild at the current scroll position; readiness stays in place");
        String locked = source.substring(source.indexOf("if(data.optBoolean(\"locked\"))"),
                source.indexOf("JSONObjectphone=data.optJSONObject(\"phone\");",
                        source.indexOf("if(data.optBoolean(\"locked\"))")));
        check(locked.contains("snapshot=null;")
                        && locked.contains("updateInfoPcRows(infoDialog,null,pcConnection(null));"),
                "A locked snapshot must refresh the computer group using the cleared snapshot");
        check(source.contains("InfoPageBuilder.setRowValue(dialog.findViewById(R.id.info_pc),"
                                + "getString(R.string.info_field_name),pcText);")
                        && source.contains("InfoPageBuilder.setRowValue(dialog.findViewById(R.id.info_pc_id),"
                                + "getString(R.string.info_field_id),idText);")
                        && source.contains("InfoPageBuilder.setRowValue(pairingView,"
                                + "getString(R.string.info_field_pairing),infoPairingStatus(rows.pairing));")
                        && source.contains("InfoPageBuilder.setRowValue(infoDialog.findViewById(R.id.info_theme_value),"
                                + "getString(R.string.info_field_theme),getString(UiSettings.themeCaption(choice)));"),
                "Live Name, ID, Pairing and Theme updates must refresh their parent descriptions");
        check(source.contains("Connectionstatus=SettingsPcState.infoConnection("
                                + "infoPcConnection,cableConnected,offline);")
                        && source.contains("infoPcStatus(status));")
                        && source.contains("SettingsPcState.tone(status)")
                        && source.contains("caseUSB_DISCONNECTED:returngetString(R.string.info_usb_disconnected);")
                        && source.contains("caseUNAVAILABLE:returngetString(R.string.info_unavailable);"),
                "Info status text and tone must use the same cable and availability state");
        System.out.println("InfoRefreshSourceGuardTest: OK");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
