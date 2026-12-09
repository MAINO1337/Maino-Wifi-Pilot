package za.co.wifipilot.ai;

interface IUserService {
    void destroy() = 16777114;
    String getSystemStatus() = 1;
    String applyMobileDataPolicy(boolean wifiInternetValidated) = 2;
    String setMobileDataEnabled(boolean enabled) = 3;
    String getWifiSystemStatus() = 4;
    String recoverWifiConnection() = 5;
    String runTerminalCommand(String command) = 6;
    String injectWifiWorkarounds() = 7;
}
