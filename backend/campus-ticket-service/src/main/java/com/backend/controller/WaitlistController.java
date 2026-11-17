package com.backend.controller;

import com.backend.common.Result;
import com.backend.service.WaitlistService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/waitlist")
public class WaitlistController {

    private final WaitlistService waitlist;

    public WaitlistController(WaitlistService waitlist) {
        this.waitlist = waitlist;
    }

    public record JoinRequest(Long activityId, Long tierId) {
    }

    @PostMapping
    public Result join(@RequestBody JoinRequest request) {
        if (request.activityId() == null || request.tierId() == null) {
            throw new IllegalArgumentException("活动和票档不能为空");
        }
        WaitlistService.JoinResult result = waitlist.join(request.activityId(), request.tierId());
        String message = "PROMOTED".equals(result.status())
                ? "已递补并报名成功" : "已加入候补";
        return Result.success(message, result);
    }

    @GetMapping("/mine")
    public Result mine() {
        return Result.success(waitlist.mine());
    }

    @PutMapping("/{id}/cancel")
    public Result cancel(@PathVariable Long id) {
        waitlist.leave(id);
        return Result.success("已退出候补", null);
    }
}
