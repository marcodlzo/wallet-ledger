package com.example.wallet;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.example.wallet.account.Account;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/** Keeps the structure of the code as it is meant to be, also after many changes. */
class ArchitectureTest {

	private static final JavaClasses CLASSES = new ClassFileImporter()
		.withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
		.importPackages("com.example.wallet");

	@Test
	void packagesDoNotDependOnEachOtherInACircle() {
		slices().matching("com.example.wallet.(*)..").should().beFreeOfCycles().check(CLASSES);
	}

	@Test
	void usersAndAccountsDoNotKnowTheLedger() {
		noClasses().that()
			.resideInAnyPackage("..user..", "..account..", "..security..", "..ratelimit..", "..money..")
			.should()
			.dependOnClassesThat()
			.resideInAPackage("..ledger..")
			.check(CLASSES);
	}

	/** It gets a callback instead, so a new reason to move money does not change the ledger. */
	@Test
	void theLedgerDoesNotKnowTheFeaturesOnTopOfIt() {
		noClasses().that()
			.resideInAnyPackage("..ledger..", "..user..", "..account..", "..security..", "..ratelimit..", "..money..")
			.should()
			.dependOnClassesThat()
			.resideInAnyPackage("..cashout..", "..moneyrequest..")
			.check(CLASSES);
	}

	@Test
	void theFeaturesOnTopOfTheLedgerDoNotKnowEachOther() {
		slices().matching("com.example.wallet.(cashout|moneyrequest)..").should().notDependOnEachOther().check(CLASSES);
	}

	@Test
	void onlyTheLedgerServiceChangesABalance() {
		methods().that()
			.areDeclaredIn(Account.class)
			.and()
			.haveName("apply")
			.should()
			.onlyBeCalled()
			.byClassesThat()
			.haveSimpleName("LedgerService")
			.check(CLASSES);
	}

	@Test
	void nothingIsStoredAsAFloatingPointNumber() {
		noFields().should()
			.haveRawType(double.class)
			.orShould()
			.haveRawType(float.class)
			.orShould()
			.haveRawType(Double.class)
			.orShould()
			.haveRawType(Float.class)
			.check(CLASSES);
	}

}
