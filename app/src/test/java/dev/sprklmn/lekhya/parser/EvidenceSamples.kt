package dev.sprklmn.lekhya.parser

/**
 * The samples from the mandate and bill false-positive diagnosis, with their expected results. M = UPI
 * mandate messages, A = Airtel bill messages, B = other notices, N = merchant receipts, R = refunds, G = genuine debits, X = further genuine
 * debit shapes. Only G1 is a verbatim public SMS and M7 is SBI's published e-mandate template; the rest are
 * reconstructed from those shapes.
 */
internal object EvidenceSamples {
    data class Sample(
        val id: String,
        val sender: String,
        val body: String,
        /** DEBIT or CREDIT for a transaction, otherwise the expected [RejectReason] name. */
        val expected: String,
        /** Rupees, e.g. "999.00"; only for transactions. */
        val amount: String? = null,
    ) {
        val shouldCount get() = expected == "DEBIT" || expected == "CREDIT"
        fun raw(sender: String = this.sender) = RawSms(id = 1, sender = sender, body = body, date = 1_000L)
    }

    val SHOULD_REJECT = listOf(
        Sample("M1", "AX-SBIUPI-S", "Dear SBI UPI User, APPLE MEDIA SERVICES has sent you a UPI Mandate collect request of Rs 999.00 (Frequency: Monthly). Approve or decline in your UPI app. If not initiated by you, decline the request. -SBI", "REQUEST"),
        Sample("M2", "AX-SBIUPI-S", "Dear SBI UPI User, you have received a UPI Mandate collect request from Apple Services for Rs.999.00. Open BHIM SBI Pay or YONO to approve. -SBI", "REQUEST"),
        Sample("M3", "AX-SBIUPI-S", "Dear SBI UPI User, UPI Mandate collect request from APPLE for Rs 999.00 is pending. On approval Rs 999.00 shall be debited from A/c X1234 as per the mandate. -SBI", "REQUEST"),
        Sample("M4", "AX-SBIUPI-S", "UPI Mandate collect request from APPLE for Rs 999.00. Amount will be debited from A/c X1234 on approval. -SBI", "FUTURE"),
        Sample("M5", "AX-SBIUPI-S", "Dear SBI UPI User, UPI Mandate collect request from APPLE MEDIA SERVICES for Rs 999.00 is pending for your approval. -SBI", "NO_DIRECTION"),
        Sample("M7", "AX-SBIINB-S", "Dear Customer, Your APPLE MEDIA SERVICES e-mandate (SI0000000001) payment for Rs. 999.00 is due on 05/10/2026 and will be processed through SBI Debit Card ending 1234.", "BILL_REMINDER"),
        Sample("A1", "AD-AIRBIL-S", "Dear Customer, your bill for Airtel mobile 98XXXXXX10 is Rs 649.56, due date 11-10-2026. Pay on Airtel Thanks app: i.airtel.in/pay . Please ignore if already paid.", "BILL_NOTICE"),
        Sample("A2", "AD-AIRBIL-S", "Your bill for Airtel mobile 98XXXXXX10 of Rs 649.56 has been generated. Pay by 11-Oct-26 to avoid late fee. Ignore if paid.", "BILL_NOTICE"),
        Sample("A3", "AD-AIRBIL-S", "Dear Customer, bill for your Airtel mobile 98XXXXXX10 of Rs 649.56 is due on 11-10-2026. Pay on Airtel Thanks app.", "BILL_REMINDER"),
        Sample("A4", "AD-AIRBIL-S", "Your bill for Airtel mobile 98XXXXXX10 of Rs 649.56 has been generated, due by 11-10-26. View bill: i.airtel.in/bill", "NO_DIRECTION"),
        Sample("A5", "AD-AIRBIL-S", "Thank you! Payment of Rs 649.56 for Airtel mobile 98XXXXXX10 has been received on 08-10-26. Txn ID 1234567890.", "NOT_COMPLETED"),
        Sample("A6", "AD-AIRBIL-S", "Payment of Rs 649.56 received for Airtel mobile 98XXXXXX10. Thank you for choosing Airtel.", "NOT_COMPLETED"),
        Sample("A7", "AD-AIRBIL-S", "We have received payment of Rs 649.56 for your Airtel mobile 98XXXXXX10. Thank you.", "NOT_COMPLETED"),
        Sample("A8", "AD-AIRBIL-S", "Rs 649.56 received towards your Airtel bill. Thank you.", "NOT_COMPLETED"),
        Sample("R1", "AX-AMAZON-S", "Refund of Rs 500.00 for your order has been initiated and will be credited to your A/c XX1234 in 5-7 days", "FUTURE"),
        Sample("N1", "AX-NFLIXS-S", "We have received payment of Rs 1,499.00 from your card ending 5678 for your Netflix plan.", "NOT_COMPLETED"),
        Sample("R4", "AX-AMAZON-S", "Your refund of Rs 500.00 for order 123 is being processed and will reflect in your account within 2-4 business days", "FUTURE"),
        Sample("R10", "AX-AMAZON-S", "Refund of Rs 500.00 has been initiated and will get credited to your A/c XX1234 within 5-7 working days", "FUTURE"),
        Sample("R11", "AX-AMAZON-S", "Refund of Rs 500.00 has been initiated and once processed will be credited to your A/c XX1234", "FUTURE"),
        Sample("B4", "AX-HDFCBK-S", "EMI of Rs 4,500 for loan A/c XX1234 will be presented on 05-10-26. Please ignore if already paid.", "BILL_NOTICE"),
        Sample("B5", "AX-HDFCBK-S", "Total amt due Rs 5,000 on HDFC Bank Card XX5678; pay by 10-10-26. Ignore if paid.", "BILL_NOTICE"),
        Sample("B6", "AX-SBIUPI-S", "Your UPI Mandate for Rs 999.00 to APPLE has been revoked successfully. Amount will not be debited from A/c X1234. -SBI", "MANDATE"),
        Sample("B9", "AX-HDFCBK-S", "UPI AutoPay: Rs 999.00 to be debited from A/c XX1234 on 05-10-26 towards APPLE MEDIA SERVICES. UMN 8a1b2c3d@hdfcbank", "MANDATE"),
        Sample("B11", "AX-HDFCBK-S", "Your A/c XX1234 will get debited with Rs 999.00 on 05-10-26 towards APPLE mandate", "MANDATE"),
        Sample("B12", "AX-ICICIB-S", "Your A/c XX1234 will be auto-debited for Rs 999.00 on 05-10-26 towards NETFLIX mandate", "MANDATE"),
        Sample("B10", "AX-ICICIB-S", "Payment request of Rs 1,500 sent to you by xyz@ybl on ICICI Bank UPI. Pay only if you know the requester.", "REQUEST"),
    )

    val SHOULD_COUNT = listOf(
        Sample("G1", "VM-SBIUPI", "Dear UPI user A/C X1234 debited by 150.0 on date 05Mar24 trf to SWIGGY Refno 406512345678. If not u? call 1800111109. -SBI", "DEBIT", "150.00"),
        Sample("G2", "AX-SBIUPI-S", "Dear UPI user A/C X1234 debited by 999.0 on date 05Oct26 trf to APPLE MEDIA SERV Refno 527812345678. If not u? call 1800111109. -SBI", "DEBIT", "999.00"),
        Sample("G7", "AX-ICICIB-S", "Rs 999.00 auto-debited from A/c XX1234 on 05-10-26 towards NETFLIX. Ref 527812345678", "DEBIT", "999.00"),
        Sample("G3", "AX-SBIUPI-S", "Rs.999.00 debited from A/c XX1234 on 05-10-26 towards UPI Mandate (AutoPay) to APPLE MEDIA SERVICES. UPI Ref 527812345678. -SBI", "DEBIT", "999.00"),
        Sample("G4", "AX-SBICRD-S", "Rs.999.00 spent on your SBI Credit Card ending 1234 at APPLE.COM/BILL on 05/10/26. Not you? Call 18001801290.", "DEBIT", "999.00"),
        Sample("G6", "VM-PAYTMB-S", "Paid Rs.120.00 to Chai Point from Paytm Wallet. Txn ID 12345678901.", "DEBIT", "120.00"),
        Sample("X1", "AX-HDFCBK-S", "Rs. 500.00 has been successfully debited from your A/c XX1234 on 02-10-26 towards UPI Ref 427512345678.", "DEBIT", "500.00"),
        Sample("X2", "AX-CANBNK-S", "Your A/c XX1234 is debited for Rs 500.00 on 02-10-26. UPI Ref 427512345678.", "DEBIT", "500.00"),
        Sample("X3", "AX-AXISBK-S", "A/c XX1234 debited with INR 500.00 on 02-10-26 at AMAZON. Ref 427512345678.", "DEBIT", "500.00"),
        Sample("X4", "AX-PNBSMS-S", "Debited from A/c XX1234 for Rs 500.00 on 02-10-26. UPI Ref 427512345678.", "DEBIT", "500.00"),
        Sample("X5", "AX-ICICIB-S", "Thank you for using your Card XX5678 for a purchase of Rs 1,000.00 at FLIPKART on 02-10-26.", "DEBIT", "1000.00"),
        Sample("X6", "AX-BOIIND-S", "Your A/c XX1234 is debited on 02-10-26 for Rs 500.00. UPI Ref 427512345678.", "DEBIT", "500.00"),
        Sample("X7", "AX-SBIUPI-S", "Dear UPI user A/C X1234 credited by Rs500 on 02Oct26 from ramesh@okaxis. Ref 427512345678. -SBI", "CREDIT", "500.00"),
        Sample("X8", "AX-HDFCBK-S", "You have received a payment of Rs 500.00 in A/c XX1234 from RAMESH KUMAR on 02-10-26.", "CREDIT", "500.00"),
        Sample("X9", "AX-KOTAKB-S", "Sent Rs.500.00 from Kotak Bank AC X1234 to swiggy@icici on 02-10-26. UPI Ref 427512345678.", "DEBIT", "500.00"),
        Sample("R2", "AX-HDFCBK-S", "Refund of Rs 500.00 for your order has been credited to your A/c XX1234 on 02-10-26.", "CREDIT", "500.00"),
        Sample("R5", "AX-HDFCBK-S", "Rs 500.00 refund credited to your A/c XX1234 from AMAZON on 02-10-26", "CREDIT", "500.00"),
        Sample("R6", "AX-HDFCBK-S", "Your A/c No. XX1234 has received Rs 500.00 from RAMESH", "CREDIT", "500.00"),
        Sample("R8", "AX-HDFCBK-S", "Your A/c. XX1234 has received Rs. 500.00 from RAMESH", "CREDIT", "500.00"),
        Sample("R9", "AX-HDFCBK-S", "Refund of Rs 500.00 which was initiated on 28-09-26 has been credited to your A/c XX1234", "CREDIT", "500.00"),
        Sample("R7", "AX-HDFCBK-S", "Rs 500.00 received from Mr. Ramesh in your A/c XX1234", "CREDIT", "500.00"),
        Sample("X10", "AX-HDFCBK-S", "Rs 500.00 debited from A/c XX1234 to swiggy@icici on 02-10-26. Not you? Report within 3 days to avoid liability", "DEBIT", "500.00"),
        Sample("X11", "AX-HDFCBK-S", "Rs 2,000.00 credited to your A/c XX1234 on 02-10-26 ... It will reflect in your available balance shortly", "CREDIT", "2000.00"),
        Sample("R3", "AX-HDFCBK-S", "Rs 500.00 refunded to your A/c XX1234 by AMAZON on 02-10-26.", "CREDIT", "500.00"),
    )

    val ALL = SHOULD_REJECT + SHOULD_COUNT
}
