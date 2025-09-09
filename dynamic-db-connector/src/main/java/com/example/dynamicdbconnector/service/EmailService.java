// src/main/java/com/example/dynamicdbconnector/service/EmailService.java
package com.example.dynamicdbconnector.service;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

@Service
public class EmailService {

    @Autowired
    private JavaMailSender emailSender;

    // Use a placeholder email for sending via Mailtrap
    private String fromEmail = "test@yourdomain.com"; // Can be any valid-looking email for Mailtrap


    public void sendSimpleMessage(String to, String subject, String text) throws MailException {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromEmail);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text);
        emailSender.send(message);
        System.out.println("Email sent to " + to + " with subject: " + subject);
    }
}