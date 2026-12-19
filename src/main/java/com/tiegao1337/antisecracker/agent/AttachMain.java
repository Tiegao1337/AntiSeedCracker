package com.tiegao1337.antisecracker.agent;

import com.sun.tools.attach.VirtualMachine;

/**
 * 外部 attach 子进程入口.
 *
 * <p>由 AgentInstaller 以全 ASCII 临时路径启动, 规避 Windows 中文路径下
 * JVM attach 协议与 ProcessBuilder 的编码不一致问题.
 * 子进程 attach 到父进程 (跨进程 attach 不受 allowAttachSelf 限制).</p>
 */
public final class AttachMain {

    private AttachMain() {
    }

    public static void main(String[] args) throws Exception {
        // args[0] = 目标 JVM pid, args[1] = agent jar (ASCII 临时路径)
        VirtualMachine vm = VirtualMachine.attach(args[0]);
        try {
            vm.loadAgent(args[1]);
        } finally {
            vm.detach();
        }
    }
}
