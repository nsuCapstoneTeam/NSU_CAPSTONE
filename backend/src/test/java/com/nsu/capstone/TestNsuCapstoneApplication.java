package com.nsu.capstone;

import java.util.Arrays;
import org.springframework.boot.SpringApplication;

public class TestNsuCapstoneApplication {

    public static void main(String[] args) {
        // 앱을 띄울 때는 시험용 전부 허용 판정을 쓰지 않는다. 시연 쓰기 차단이 bootRun과 같게 돈다
        String[] arguments = Arrays.copyOf(args, args.length + 1);
        arguments[args.length] = "--nsu.test.demo-write.real-decision=true";
        SpringApplication.from(NsuCapstoneApplication::main)
                .with(TestcontainersConfiguration.class)
                .run(arguments);
    }
}
