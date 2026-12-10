package cn.bugstack;

import org.springframework.beans.factory.annotation.Configurable;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@Configurable
@EnableScheduling   //GroupBuyNotifyJob
public class Application {

    public static void main(String[] args){
        SpringApplication.run(Application.class);
    }

}
/*group-buy-market-app
    项目启动、Spring配置、线程池、MyBatis、Redis等配置

group-buy-market-trigger
    系统入口：HTTP接口、定时任务、MQ监听

group-buy-market-api
    对外接口协议：接口、RequestDTO、ResponseDTO

group-buy-market-domain
    核心业务：活动、优惠试算、锁单、结算、退款、人群标签

group-buy-market-infrastructure
    技术实现：MyBatis、Redis、数据库仓储、MQ、外部接口

group-buy-market-types
    公共类型：异常、枚举、常量、事件*/