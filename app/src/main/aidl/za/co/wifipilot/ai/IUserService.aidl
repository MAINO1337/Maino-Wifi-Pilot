package za.co.wifipilot.ai;

interface IUserService {
    void destroy() = 16777114;
    String getSystemStatus();
    String applyMobileDataPolicy(boolean wifiInternetValidated);
}
