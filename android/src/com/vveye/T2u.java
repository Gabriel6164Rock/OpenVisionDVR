package com.vveye;

/**
 * Wrapper JNI para libt2u.so (arm64-v8a / armeabi-v7a) usado pelo protocolo Raysharp RSV P2P.
 * Conecta ao servidor de nuvem p2p.anlian.co:8000 e mapeia um DVR pelo seu UID P2P para uma porta local TCP.
 */
public class T2u {

    private static volatile boolean libraryLoaded = false;

    static {
        try {
            System.loadLibrary("t2u");
            libraryLoaded = true;
        } catch (Throwable t) {
            libraryLoaded = false;
        }
    }

    public static boolean isLibraryLoaded() {
        return libraryLoaded;
    }

    public native static void Init(String svraddr, char svrport, String svrkey);
    public native static void SetPortRange(char minport, char maxport);
    public native static int AddPort(String uuid, char remote_port, char local_port);
    public native static int AddUdpPort(String uuid, char remote_port, char local_port);
    public native static int AddPortEx(String uuid, String remote_ip, char remote_port, char local_port);
    public native static int AddUdpPortEx(String uuid, String remote_ip, char remote_port, char local_port);
    public native static int AddPortV3(String uuid, String passwd, String remote_ip, char remote_port, char local_port);
    public native static int AddUdpPortV3(String uuid, String passwd, String remote_ip, char remote_port, char local_port);
    public native static void DelPort(char port);
    public native static void DelUdpPort(char port);
    public native static int PortStatus(char port);
    public native static int UdpPortStatus(char port);
    public native static int PortStatusEx(char port, byte[] buff, int buffsize);
    public native static int UdpPortStatusEx(char port, byte[] buff, int buffsize);
    public native static int Status();
    public native static int Query(String uuid);
    public native static int QueryEx(String uuid, byte[] buff, int buffsize, byte[] ipaddr, int ipsize);
    public native static int Search(byte[] buff, int buffsize);
    public native static int SearchDVR(String uuid, byte[] outbuff, int buffsize);
    public native static void Exit();
}
