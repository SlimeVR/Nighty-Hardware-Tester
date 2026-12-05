package dev.slimevr.database

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import dev.slimevr.logger.LogManager
import dev.slimevr.testing.DeviceTest
import dev.slimevr.testing.TestStatus
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpRequest.BodyPublishers
import java.net.http.HttpResponse
import java.net.http.HttpResponse.BodyHandlers
import java.net.http.HttpTimeoutException
import java.net.SocketException
import java.time.Duration
import java.time.Instant
import java.util.logging.Level
import java.util.logging.Logger

class RemoteTestingDatabase(
    val rpc_url: String,
    val rpc_password: String,
    val testerName: String,
    val testType: String,
    val logger: Logger
) : TestingDatabase {

    companion object {
        val HTTP_RETRIES = 3
        val REQUEST_TIMEOUT = Duration.ofSeconds(10)
        val SELF_REPORT_ID = "SELF"
    }

    val httpClient = HttpClient.newHttpClient()
    val httpRequestBuilder = HttpRequest.newBuilder(URI.create(rpc_url))
        .timeout(REQUEST_TIMEOUT)
        .header("Content-Type", "application/json")
        .header("Authorization", rpc_password)

    override fun sendTestData(device: DeviceTest): String {
        var deviceName = device.deviceId
        var reportName = testerName
        if(device.deviceId.isBlank()) {
            return "No ID, not sent"
        } else if(device.deviceId.contentEquals(SELF_REPORT_ID)) {
            deviceName = testerName
            reportName = "self-test"
        }
        val writer = ObjectMapper().writer().with(SerializationFeature.INDENT_OUTPUT)
        val body = ApiRequestBody("insert_test_report", toReport(device, deviceName, reportName))
        val json = writer.writeValueAsString(body)
        val request = httpRequestBuilder.POST(BodyPublishers.ofString(json)).build()
        var response: HttpResponse<String>? = null
        for(i in 1..HTTP_RETRIES) {
            try {
                response = httpClient.send(request, BodyHandlers.ofString())
                break
            } catch(ex: SocketException) {
                if(i < HTTP_RETRIES) {
                    logger.warning("HTTP Timeout: ${ex.message}. Retry... $i")
                    LogManager.global.info("JSON:\n${json}")
                    continue
                }
            } catch(ex: Exception) {
                val exList = arrayOf(HttpTimeoutException::class, SocketException::class)
                if(i < HTTP_RETRIES && (ex::class in exList)) {
                    logger.warning("HTTP Timeout: ${ex.message}. Retry... $i")
                    LogManager.global.info("JSON:\n${json}")
                    continue
                }
                throw ex
            }
        }
        return "${response!!.statusCode()}: ${response.body()}"
    }

    fun isOK(response: String) = response.startsWith("200")

    override fun toString(): String = "Remote DB: Endpoint=$rpc_url, Report=$testType, Tester=$testerName"

    private fun toReport(device: DeviceTest, deviceName: String, reportName: String) = TestReport(
        deviceName,
        reportName,
        toTestValues(device),
        testerName,
        if (device.testStatus == TestStatus.PASS) "succeeded" else "failed",
        Instant.ofEpochMilli(device.startTime).toString(),
        Instant.ofEpochMilli(device.endTime).toString()
    )

    private fun toTestValues(device: DeviceTest) = device.testsList.map {
        TestReportValue(
            it.testName,
            "-", // No condition provided (minimize data)
            it.endValue.ifEmpty { "<empty>" },
            it.log,
            it.status != TestStatus.PASS,
            Instant.ofEpochMilli(it.timeStart).toString(),
            Instant.ofEpochMilli(it.timeEnd).toString()
        )
    }

    data class ApiRequestBody(
        val method: String,
        val params: TestReport
    )

    data class TestReport(
        val id: String, // string().trimmed().min(1)
        val type: String, // string().trimmed().min(1)
        val values: List<TestReportValue>, // array(TestReportValue)
        val tester: String, // string().trimmed().min(1)
        val state: String, // enum(["failed", "succeeded"]).nullish()
        val startedAt: String, // string().datetime()
        val endedAt: String, // string().datetime()
    )

    data class TestReportValue(
        val step: String, // string().trimmed().min(1)
        val condition: String, // string().trimmed().min(1)
        val value: String, // string().trimmed().min(1)
        val logs: String?, // string().nullable()
        val failed: Boolean, // boolean()
        val startedAt: String, // string().datetime()
        val endedAt: String, // string().datetime()
    )
}
