package in.secureedge.lending.platform.notification.repository;

import in.secureedge.lending.platform.notification.model.Notification;

import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
}
