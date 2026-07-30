import com.sun.tools.attach.VirtualMachine;

import javax.management.MBeanServerConnection;
import javax.management.ObjectName;
import javax.management.remote.JMXConnector;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;

/**
 * 仅供本地故障演练：通过 Spring Boot Admin MBean 关闭指定 Runtime。
 *
 * <p>该方式会执行 Spring Context close 和 Rabbit Listener 的优雅停机，
 * 与 Stop-Process 制造的进程崩溃语义不同。</p>
 */
public final class AgentRuntimeShutdown {
    private static final String ADMIN_MBEAN =
            "org.springframework.boot:type=Admin,name=SpringApplication";

    private AgentRuntimeShutdown() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1 || !args[0].matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("必须提供 Runtime PID");
        }
        String address;
        VirtualMachine vm = VirtualMachine.attach(args[0]);
        try {
            address = vm.startLocalManagementAgent();
        } finally {
            vm.detach();
        }
        JMXServiceURL serviceUrl = new JMXServiceURL(address);
        JMXConnector connector = JMXConnectorFactory.connect(serviceUrl);
        MBeanServerConnection connection =
                connector.getMBeanServerConnection();
        connection.invoke(
                new ObjectName(ADMIN_MBEAN),
                "shutdown",
                new Object[0],
                new String[0]
        );
        // 目标 JVM 会在 invoke 返回前关闭 RMI；此处不能再远程 close。
    }
}
