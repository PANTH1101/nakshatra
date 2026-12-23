package com.nakshatra.auth.entity;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import java.lang.reflect.Field;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthEntityMappingTest {

    @Test
    void roleEnumDefinesExpectedValues() {
        assertThat(Role.values()).containsExactly(Role.APPLICANT, Role.RECRUITER, Role.ADMIN);
    }

    @Test
    void userStatusEnumDefinesExpectedValues() {
        assertThat(UserStatus.values()).containsExactly(
                UserStatus.PENDING_VERIFICATION,
                UserStatus.ACTIVE,
                UserStatus.SUSPENDED);
    }

    @Test
    void entitiesMapToExpectedTablesInAppSchema() {
        assertTable(User.class, "users");
        assertTable(RefreshToken.class, "refresh_tokens");
        assertTable(UserVerificationToken.class, "user_verification_tokens");
        assertTable(PasswordResetToken.class, "password_reset_tokens");
    }

    @Test
    void entitiesUseUuidIdentifiersWithGeneratedValue() throws NoSuchFieldException {
        assertUuidId(User.class);
        assertUuidId(RefreshToken.class);
        assertUuidId(UserVerificationToken.class);
        assertUuidId(PasswordResetToken.class);
    }

    @Test
    void userEnumsUseStringPersistenceAndLazyRolesCollection() throws NoSuchFieldException {
        Field statusField = User.class.getDeclaredField("status");
        assertThat(statusField.getAnnotation(Enumerated.class).value()).isEqualTo(EnumType.STRING);
        assertThat(statusField.getAnnotation(Column.class).length()).isEqualTo(50);

        Field rolesField = User.class.getDeclaredField("roles");
        assertThat(rolesField.getAnnotation(ElementCollection.class).fetch()).isEqualTo(FetchType.LAZY);
        assertThat(rolesField.getAnnotation(Enumerated.class).value()).isEqualTo(EnumType.STRING);
        assertThat(rolesField.getAnnotation(Column.class).name()).isEqualTo("role");
        assertThat(rolesField.getAnnotation(Column.class).length()).isEqualTo(50);

        CollectionTable collectionTable = rolesField.getAnnotation(CollectionTable.class);
        assertThat(collectionTable.schema()).isEqualTo("app");
        assertThat(collectionTable.name()).isEqualTo("user_roles");
        assertThat(collectionTable.joinColumns()).hasSize(1);
        assertThat(collectionTable.joinColumns()[0].name()).isEqualTo("user_id");
    }

    @Test
    void tokenAssociationsUseLazyFetching() throws NoSuchFieldException {
        assertLazyManyToOne(RefreshToken.class, "user");
        assertLazyManyToOne(UserVerificationToken.class, "user");
        assertLazyManyToOne(PasswordResetToken.class, "user");

        Field replacedByField = RefreshToken.class.getDeclaredField("replacedBy");
        assertThat(replacedByField.getAnnotation(OneToOne.class).fetch()).isEqualTo(FetchType.LAZY);
        assertThat(replacedByField.getAnnotation(JoinColumn.class).name()).isEqualTo("replaced_by_id");
    }

    @Test
    void userPreventsDuplicateRoles() {
        User user = new User("applicant@example.com", "secret-hash", UserStatus.PENDING_VERIFICATION);

        assertThat(user.addRole(Role.APPLICANT)).isTrue();
        assertThat(user.addRole(Role.APPLICANT)).isFalse();
        assertThat(user.addRole(Role.RECRUITER)).isTrue();
        assertThat(user.getRoles()).containsExactlyInAnyOrder(Role.APPLICANT, Role.RECRUITER);
    }

    @Test
    void toStringDoesNotExposePasswordOrTokenHashes() {
        User user = new User("applicant@example.com", "bcrypt-secret-hash", UserStatus.ACTIVE);
        RefreshToken refreshToken = new RefreshToken(
                user, "refresh-token-hash-secret", UUID.randomUUID(), Instant.now().plusSeconds(3600));
        UserVerificationToken verificationToken = new UserVerificationToken(
                user, "verification-token-hash-secret", Instant.now().plusSeconds(3600));
        PasswordResetToken resetToken = new PasswordResetToken(
                user, "reset-token-hash-secret", Instant.now().plusSeconds(3600));

        assertThat(user.toString()).doesNotContain("bcrypt-secret-hash");
        assertThat(refreshToken.toString()).doesNotContain("refresh-token-hash-secret");
        assertThat(verificationToken.toString()).doesNotContain("verification-token-hash-secret");
        assertThat(resetToken.toString()).doesNotContain("reset-token-hash-secret");
    }

    @Test
    void transientEntitiesAreNotEqual() {
        User first = new User("a@example.com", null, UserStatus.PENDING_VERIFICATION);
        User second = new User("a@example.com", null, UserStatus.PENDING_VERIFICATION);

        assertThat(first).isNotEqualTo(second);
        assertThat(first.hashCode()).isEqualTo(second.hashCode());
    }

    private static void assertTable(Class<?> entityClass, String expectedTableName) {
        Table table = entityClass.getAnnotation(Table.class);
        assertThat(table).isNotNull();
        assertThat(table.schema()).isEqualTo("app");
        assertThat(table.name()).isEqualTo(expectedTableName);
    }

    private static void assertUuidId(Class<?> entityClass) throws NoSuchFieldException {
        Field idField = entityClass.getDeclaredField("id");
        assertThat(idField.getType()).isEqualTo(UUID.class);
        assertThat(idField.isAnnotationPresent(Id.class)).isTrue();
        GeneratedValue generatedValue = idField.getAnnotation(GeneratedValue.class);
        assertThat(generatedValue).isNotNull();
        assertThat(generatedValue.strategy()).isEqualTo(GenerationType.UUID);
    }

    private static void assertLazyManyToOne(Class<?> entityClass, String fieldName) throws NoSuchFieldException {
        Field field = entityClass.getDeclaredField(fieldName);
        ManyToOne manyToOne = field.getAnnotation(ManyToOne.class);
        assertThat(manyToOne).isNotNull();
        assertThat(manyToOne.fetch()).isEqualTo(FetchType.LAZY);
        assertThat(manyToOne.optional()).isFalse();
        JoinColumn joinColumn = field.getAnnotation(JoinColumn.class);
        assertThat(joinColumn).isNotNull();
        assertThat(joinColumn.name()).isEqualTo("user_id");
    }
}
