package atm.hardware;

/** 本地模拟收信封的传感器结果。取消时不改变银行状态。 */
public final class DepositSlot {
    public boolean isEnvelopeReceived(boolean sensorValue) { return sensorValue; }
}
