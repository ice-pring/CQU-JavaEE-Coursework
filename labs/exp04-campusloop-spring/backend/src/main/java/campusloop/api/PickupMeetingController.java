package campusloop.api;

import campusloop.application.PickupMeetings;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/orders/{id}/meeting")
class PickupMeetingController {
  private final PickupMeetings meetings;
  private final CurrentActor actors;
  private final MemberFeed feed;

  PickupMeetingController(PickupMeetings meetings, CurrentActor actors, MemberFeed feed) {
    this.meetings = meetings;
    this.actors = actors;
    this.feed = feed;
  }

  @GetMapping
  PickupMeetings.View read(@PathVariable long id, Authentication authentication, HttpServletRequest request) {
    return meetings.view(actors.subject(authentication, request), id);
  }

  @PostMapping
  // 提议或确认后返回新预约，双方页面通过会话变更信号同步卡片。
  PickupMeetings.View change(@PathVariable long id, @RequestBody Change input,
      Authentication authentication, HttpServletRequest request) {
    var result = meetings.change(actors.subject(authentication, request), id,
        input.action(), input.version(), input.startsAt(), input.place());
    feed.changed("order", id);
    return result;
  }

  record Change(String action, int version, Instant startsAt, String place) {}
}
