package com.lezzat.b2b2c.frozenfood.repository;

import com.lezzat.b2b2c.frozenfood.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessage, UUID> {

    @Query("""
            SELECT m
            FROM ChatMessage m
            JOIN FETCH m.customer
            WHERE m.customer.idUser = :idCustomer
            ORDER BY m.createdAt ASC, m.idMessage ASC
            """)
    List<ChatMessage> findByCustomerIdOrderByCreatedAtAsc(@Param("idCustomer") UUID idCustomer);

    @Query("""
            SELECT m
            FROM ChatMessage m
            JOIN FETCH m.customer
            ORDER BY m.createdAt ASC, m.idMessage ASC
            """)
    List<ChatMessage> findAllWithCustomerOrderByCreatedAtAsc();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE ChatMessage m
            SET m.isRead = true
            WHERE m.customer.idUser = :idCustomer
              AND m.senderRole = :senderRole
              AND m.isRead = false
            """)
    int markAsReadByCustomerAndSenderRole(
            @Param("idCustomer") UUID idCustomer,
            @Param("senderRole") String senderRole
    );
}
