package com.lezzat.b2b2c.frozenfood.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import com.lezzat.b2b2c.frozenfood.entity.Customer;

@Repository
public interface CustomerRepository extends JpaRepository<Customer, UUID> {

    @Query("SELECT c FROM Customer c WHERE c.email = :email AND c.deletedAt IS NULL")
    Optional<Customer> findByEmail(@Param("email") String email);

    @Query("SELECT CASE WHEN COUNT(c) > 0 THEN true ELSE false END FROM Customer c " +
           "WHERE c.email = :email AND c.idUser <> :idUser AND c.deletedAt IS NULL")
    boolean existsByEmailAndIdUserNot(@Param("email") String email, @Param("idUser") UUID idUser);

    @Query("SELECT c FROM Customer c WHERE UPPER(c.tipeAkun) = UPPER(:tipeAkun) AND c.deletedAt IS NULL " +
           "ORDER BY c.createdAt DESC")
    List<Customer> findByTipeAkunIgnoreCaseOrderByCreatedAtDesc(@Param("tipeAkun") String tipeAkun);

    @Query("SELECT c FROM Customer c WHERE c.deletedAt IS NULL ORDER BY c.createdAt DESC")
    List<Customer> findAllByDeletedAtIsNull();

    @Query("SELECT c FROM Customer c WHERE c.idUser = :idUser AND c.deletedAt IS NULL")
    Optional<Customer> findByIdAndDeletedAtIsNull(@Param("idUser") UUID idUser);
}
