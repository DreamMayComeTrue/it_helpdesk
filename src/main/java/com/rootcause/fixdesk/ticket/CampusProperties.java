package com.rootcause.fixdesk.ticket;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings under {@code campus.security.*}. The phone number is shown next to the
 * "is anyone in danger" question: FixDesk supports emergency response, it does not
 * replace the emergency phones.
 */
@ConfigurationProperties(prefix = "campus.security")
public record CampusProperties(@DefaultValue("TO_BE_CONFIRMED") String phone) {
}
