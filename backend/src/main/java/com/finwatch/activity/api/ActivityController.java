package com.finwatch.activity.api;

import com.finwatch.activity.application.ActivityService;
import com.finwatch.activity.application.PlatformActivity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public, because the home page shows it before anyone signs in. */
@RestController
class ActivityController {
    private final ActivityService activity;

    ActivityController(ActivityService activity) {
        this.activity = activity;
    }

    @GetMapping("/api/v1/activity")
    PlatformActivity current() {
        return activity.current();
    }
}
