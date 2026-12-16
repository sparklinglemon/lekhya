package dev.sprklmn.lekhya.parser

/**
 * The samples from the mandate and bill false-positive diagnosis, with their expected results. M = UPI
 * mandate messages, A = Airtel bill messages, B = other notices, N = merchant receipts, R = refunds, G = genuine debits, X = further genuine
 * debit shapes, P = bank formats from a review of another tracker's test messages, Q = what those formats must still
 * reject. Only G1 is a verbatim public SMS and M7 is SBI's published e-mandate template; the rest are reconstructed
 * from those shapes.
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
        Sample("Q1", "AX-KOTAKB-S", "OTP123456 to confirm Rs. 5000 debited from your Kotak Bank a/c XX1111. Do not share it with anyone.", "OTP"),
        Sample("Q2", "JD-ICICIT-S", "ICICI BANK NEFT Transaction with reference number IN00000000000000 for Rs. 22050.00 has been credited to the beneficiary account on 01-02-2026 at 10:32:51", "NOT_COMPLETED"),
        Sample("Q3", "JM-INDUSB-S", "Net interest INR 96.61 paid on your IndusInd Deposit No 371***060020 on 30/06/26. Call 18602677777 for assistance - IndusInd Bank", "NOT_COMPLETED"),
        Sample("Q4", "VM-CBSSBI-S", "Rs 40,62,970.00 has been credited in CA no. XXXXX000000 of SAMPLE TRADERS. Please Contact customer to explore possibility of retention of funds in CA-SBI", "PROMO"),
        Sample("Q5", "AD-AIRBIL-S", "Payment of Rs 649.56 for Airtel mobile 98XXXXXX10 was successful. Thank you for choosing Airtel.", "NO_DIRECTION"),
        Sample("Q6", "AX-BOBSMS-S", "Your A/c XX1234 balance is Rs 50,000.00 CR as on 02-10-26", "NO_DIRECTION"),
        Sample("Q7", "AX-SIBSMS-S", "Upcoming debit: Rs 999.00 on 05-10-26 towards NETFLIX mandate from A/c X7477", "MANDATE"),
        Sample("Q8", "AX-HDFCBK-S", "Your payment of Rs 500.00 from A/c XX1234 is to be made on 05-10-26", "NO_DIRECTION"),
        Sample("Q9", "AX-HDFCBK-S", "Payment of Rs 500.00 from A/c XX1234 to NETFLIX failed. It will be retried.", "FAILED"),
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
        Sample("P1", "VM-ICICIT-S", "ICICI Bank Account XX566 credited:Rs. 18,832.00 on 28-Feb-26. Info INF*000169831922*IQBO SAL FE. Available Balance is Rs. 28,076.14.", "CREDIT", "18832.00"),
        Sample("P2", "AD-INDUSB-S", "IndusInd A/C  Debited; INR 4,500.00 Ref-ACH DR INW PAY/0000WD2CEFDT2Z58B2202320321456/Grow.Bal INR 141,999.93.Dispute-Call 18602677777-IndusInd Bank.", "DEBIT", "4500.00"),
        Sample("P3", "CP-AXISBK-S", "Spent\nCard no. XX7441\nINR 562\n01-09-26 12:04:18\nAVENUE SUPE\nAvl Lmt INR 5120.87\nSMS BLOCK 7441 to 919951860002, if not you - Axis Bank", "DEBIT", "562.00"),
        Sample("P4", "AD-HDFCBK-S", "Rs 1368.00 used on HDFC Bank PIXEL Card at TEST MERCHANT on 05/10/26 09:03.Not You? SMS BLOCKPCC 2222 to 1800000000", "DEBIT", "1368.00"),
        Sample("P5", "JM-HDFCBK-S", "A transaction of Rs. 2,379.11 was made using your HDFC Bank Pixel Play Credit Card at credpay.redbus@axis via UPI 000000000000 on 16/11/26 at 21:37. Not you? SMS BLOCKPCC 0000 to 1800000000", "DEBIT", "2379.11"),
        Sample("P6", "VM-HDFCBK-S", "Payment Successful! Rs. 12345.67 from A/c ****4321 to ACMEPAYMENTS via HDFC Bank NetBanking. Not you?Call 18002586161", "DEBIT", "12345.67"),
        Sample("P7", "VM-HDFCBK-S", "Transaction Reversed!On HDFC Bank CREDIT Card xx5555 Amt: Rs.862.16 By AMAZON                000 On 2026-08-21:05:20:26", "CREDIT", "862.16"),
        Sample("P8", "JD-KOTAKB-S", "Cashback of Rs.50.00 has been sent to your Kotak Bank A/c x5555. Credited on 14-10-26. UPI Ref 9999999999", "CREDIT", "50.00"),
        Sample("P9", "JM-KOTAKB-S", "INR 2 from Airport Lounge refunded to your Kotak Credit Card x8848 on 17-Jul-2026. Opted for EMI? Please call 18602662666 to cancel.", "CREDIT", "2.00"),
        Sample("P10", "AX-ATMSBI-S", "Dear Customer, transaction number 1234 for Rs.383.00 by SBI Debit Card 0000 done at merchant on 13Sep26 at 21:38:26. Your updated available balance is Rs.999999999. If not done by you, call 18001111", "DEBIT", "383.00"),
        Sample("P11", "JD-SBICRD-S", "Rs.90.00 \uD835\uDDCC\uD835\uDDC9\uD835\uDDBE\uD835\uDDC7\uD835\uDDCD \uD835\uDDC8\uD835\uDDC7 your SBI Credit Card ending 5667 at SUPREMEGOURMET on 13/02/26.", "DEBIT", "90.00"),
        Sample("P12", "VM-BOBTXN-S", "Rs.80.00 Dr. from A/c XX123456 on 12-11-2026. AvlBal:Rs1234.56cx. Ref:52211012345 -Bank of Baroda", "DEBIT", "80.00"),
        Sample("P13", "VM-BOBSMS-S", "Rs.500.00 Cr. to abc@ybl A/c XX789012 on 15-11-2026. AvlBal:Rs5678.90. Ref:987654321 -Bank of Baroda", "CREDIT", "500.00"),
        Sample("P14", "VM-AUBANK-S", "Dr INR 29,000.00 from A/c X7661 on 05-MAY-2026", "DEBIT", "29000.00"),
        Sample("P15", "VM-SIBSMS-S", "UPI debit:Rs.599.00 A/c X7477, 16-10-26 16:25:29 RRN: 565526068910 Bal:Rs.12345.89 Block A/c? Call18004251809-South Indian Bank", "DEBIT", "599.00"),
        Sample("P16", "VM-SIBSMS-S", "UPI Credit:INR Rs.15000.00 in A/c X2468. Info: UPI/TGRB/111222333444/ Sample Payer on 26-12-26 19:02:01.Final balance is Rs.34567.67 -South Indian Bank", "CREDIT", "15000.00"),
        Sample("P17", "JK-SCBANK-S", "Dear Customer, there is an NEFT credit of INR 48,796.00 in your account 123xxxx7655 on 1/11/2026.Available Balance:INR 97,885.05 -StanChart", "CREDIT", "48796.00"),
        Sample("P18", "AD-FEDBNK-S", "Digital Gold India Private Limited has received Rs 21.00 from your A/c 7990 via NEFT on 10-Jan-2026 12:06:17. Ref no. FBBT260103879100 - Federal Bank", "DEBIT", "21.00"),
        Sample("P19", "AD-FEDBNK-S", "Hi, payment of INR 199.00 for Netflix via e-mandate ID: NX789XYZABC on Federal Bank Debit Card 3456 is processed successfully. To manage, visit: https://www.sihub.in/managesi/federal - Federal Bank", "DEBIT", "199.00"),
        Sample("P20", "VM-FEDSCP-S", "Hi! Your txn of \u20B9882.00 at Carnatic Cafe Gurgaon In on your Scapia Federal Visa credit card was successful. Not you? Call 18002961199. -Federal Bank", "DEBIT", "882.00"),
        Sample("P21", "AX-HDFCBK-S", "Rs.500.00 credited to your A/c XX1234 on 02-10-26 towards reversal of failed UPI txn Ref 427512345678.", "CREDIT", "500.00"),
        Sample("P22", "AX-SBIUPI-S", "Dear UPI user A/C X1234 credited by Rs500 on 02Oct26 as refund of failed transaction RefNo 427512345678 -SBI", "CREDIT", "500.00"),
        Sample("P23", "AX-HDFCBK-S", "Rs.450.00 debited from A/c XX1234 on 02-10-26 to VPA swiggy@icici. Download your e-statement at hdfc.bank.in", "DEBIT", "450.00"),
        Sample("P24", "AX-ICICIB-S", "ICICI Bank Acct XX123 debited for Rs 250.00 on 02-Oct-26; Amazon credited. UPI:427512345678. Your declined txns can be viewed in iMobile", "DEBIT", "250.00"),
    )

    val ALL = SHOULD_REJECT + SHOULD_COUNT
}
