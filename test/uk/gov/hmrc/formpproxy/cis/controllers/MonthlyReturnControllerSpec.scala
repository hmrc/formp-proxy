/*
 * Copyright 2025 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package uk.gov.hmrc.formpproxy.cis.controllers

import org.mockito.ArgumentMatchers.eq as eqTo
import org.mockito.Mockito.*
import org.scalatest.concurrent.ScalaFutures
import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.must.Matchers
import org.scalatestplus.mockito.MockitoSugar
import play.api.libs.json.{JsValue, Json}
import play.api.mvc.{BodyParsers, ControllerComponents, PlayBodyParsers, Result}
import play.api.test.FakeRequest
import play.api.test.Helpers.*
import uk.gov.hmrc.auth.core.AuthConnector
import uk.gov.hmrc.formpproxy.actions.AuthOrInternalAuthAction
import uk.gov.hmrc.formpproxy.cis.models.requests.*
import uk.gov.hmrc.formpproxy.cis.models.response.*
import uk.gov.hmrc.formpproxy.cis.models.*
import uk.gov.hmrc.formpproxy.cis.services.MonthlyReturnService
import uk.gov.hmrc.formpproxy.cis.repositories.{MonthlyReturnAlreadyExistsException, MonthlyReturnNotEditableException, MonthlyReturnNotFoundException, SchemeAlreadyUpdatedException}
import uk.gov.hmrc.http.UpstreamErrorResponse
import uk.gov.hmrc.internalauth.client.test.{BackendAuthComponentsStub, StubBehaviour}
import uk.gov.hmrc.internalauth.client.*

import java.time.LocalDateTime
import scala.concurrent.{ExecutionContext, Future}

class MonthlyReturnControllerSpec extends AnyFreeSpec with Matchers with ScalaFutures with MockitoSugar {

  "MonthlyReturnController retrieveMonthlyReturns" - {

    "returns 200 with wrapper when service succeeds (happy path)" in new Setup {
      when(mockService.getAllMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.successful(nonEmptyWrapper))

      val req: FakeRequest[JsValue] = makeJsonRequest(Json.obj("instanceId" -> "abc-123"))
      val res: Future[Result]       = controller.retrieveMonthlyReturns(req)

      status(res) mustBe OK
      contentType(res) mustBe Some(JSON)
      contentAsJson(res) mustBe Json.toJson(nonEmptyWrapper)
      verify(mockService).getAllMonthlyReturns(eqTo("abc-123"))
      verifyNoMoreInteractions(mockService)
    }

    "returns 200 with empty wrapper when service returns no rows" in new Setup {
      when(mockService.getAllMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.successful(UserMonthlyReturns(Seq.empty)))

      val req = makeJsonRequest(Json.obj("instanceId" -> "abc-123"))
      val res = controller.retrieveMonthlyReturns(req)

      status(res) mustBe OK
      contentAsJson(res) mustBe Json.toJson(UserMonthlyReturns(Seq.empty))
    }

    "returns 400 when JSON body is an empty object" in new Setup {
      val req = makeJsonRequest(Json.obj())
      val res = controller.retrieveMonthlyReturns(req)

      status(res) mustBe BAD_REQUEST
      (contentAsJson(res) \ "message").as[String] mustBe "Invalid JSON body"
      verifyNoInteractions(mockService)
    }

    "returns 400 when instanceId is missing" in new Setup {
      val req = makeJsonRequest(Json.obj("somethingElse" -> "oops"))
      val res = controller.retrieveMonthlyReturns(req)

      status(res) mustBe BAD_REQUEST
      (contentAsJson(res) \ "message").as[String] mustBe "Invalid JSON body"
      verifyNoInteractions(mockService)
    }

    "propagates UpstreamErrorResponse (status & message)" in new Setup {
      val err = UpstreamErrorResponse("formp failed", BAD_GATEWAY, BAD_GATEWAY)
      when(mockService.getAllMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.failed(err))

      val req = makeJsonRequest(Json.obj("instanceId" -> "abc-123"))
      val res = controller.retrieveMonthlyReturns(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      (contentAsJson(res) \ "message").as[String] must include("Unexpected error")
    }

    "returns 500 with generic message on unexpected exception" in new Setup {
      when(mockService.getAllMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req = makeJsonRequest(Json.obj("instanceId" -> "abc-123"))
      val res = controller.retrieveMonthlyReturns(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      (contentAsJson(res) \ "message").as[String] mustBe "Unexpected error"
    }
  }

  "MonthlyReturnController createNilMonthlyReturn" - {

    "returns 201 with status when service succeeds" in new Setup {
      val request  = CreateNilMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2,
        decInformationCorrect = "Y",
        decNilReturnNoPayments = "Y"
      )
      val response = CreateNilMonthlyReturnResponse(status = "STARTED")

      when(mockService.createNilMonthlyReturn(eqTo(request)))
        .thenReturn(Future.successful(response))

      // Typed request body matches Action[CreateNilMonthlyReturnRequest]
      val req: FakeRequest[CreateNilMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return/nil/create")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.createNilMonthlyReturn(req)

      status(res) mustBe CREATED
      contentType(res) mustBe Some(JSON)
      contentAsJson(res) mustBe Json.obj("status" -> "STARTED")

      verify(mockService).createNilMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }

    "propagates UpstreamErrorResponse" in new Setup {
      val request = CreateNilMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2,
        decInformationCorrect = "Y",
        decNilReturnNoPayments = "Y"
      )
      val err     = UpstreamErrorResponse("formp failed", BAD_GATEWAY, BAD_GATEWAY)

      when(mockService.createNilMonthlyReturn(eqTo(request)))
        .thenReturn(Future.failed(err))

      val req: FakeRequest[CreateNilMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return/nil/create")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res = controller.createNilMonthlyReturn(req)

      status(res) mustBe BAD_GATEWAY
      (contentAsJson(res) \ "message").as[String] must include("formp failed")

      verify(mockService).createNilMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }
  }

  "MonthlyReturnController updateMonthlyReturn" - {

    "returns 204 when service succeeds" in new Setup {
      val request = UpdateMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2,
        amendment = "N",
        decInformationCorrect = Some("Y"),
        decNilReturnNoPayments = Some("Y"),
        nilReturnIndicator = "Y",
        status = "STARTED",
        version = Some(1L)
      )

      when(mockService.updateMonthlyReturn(eqTo(request)))
        .thenReturn(Future.successful(()))

      val req: FakeRequest[UpdateMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.updateMonthlyReturn(req)

      status(res) mustBe NO_CONTENT
      contentAsString(res) mustBe ""

      verify(mockService).updateMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }

    "propagates UpstreamErrorResponse" in new Setup {
      val request = UpdateMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2,
        amendment = "N",
        decInformationCorrect = Some("Y"),
        decNilReturnNoPayments = Some("Y"),
        nilReturnIndicator = "Y",
        status = "STARTED",
        version = Some(1L)
      )
      val err     = UpstreamErrorResponse("formp failed", BAD_GATEWAY, BAD_GATEWAY)

      when(mockService.updateMonthlyReturn(eqTo(request)))
        .thenReturn(Future.failed(err))

      val req: FakeRequest[UpdateMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.updateMonthlyReturn(req)

      status(res) mustBe BAD_GATEWAY
      (contentAsJson(res) \ "message").as[String] must include("formp failed")

      verify(mockService).updateMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }

    "returns 500 InternalServerError when service throws NonFatal" in new Setup {
      val request = UpdateMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2,
        amendment = "N",
        decInformationCorrect = Some("Y"),
        decNilReturnNoPayments = Some("Y"),
        nilReturnIndicator = "Y",
        status = "STARTED",
        version = Some(1L)
      )

      when(mockService.updateMonthlyReturn(eqTo(request)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[UpdateMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.updateMonthlyReturn(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      contentAsJson(res) mustBe Json.obj("message" -> "Unexpected error")

      verify(mockService).updateMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }
  }

  "MonthlyReturnController updateMonthlyReturnItem" - {

    "returns 204 when service succeeds" in new Setup {
      val requestBody = UpdateMonthlyReturnItemRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        itemResourceReference = 12345L,
        totalPayments = "100.00",
        costOfMaterials = "10.00",
        totalDeducted = "18.00",
        subcontractorName = "Some Subbie",
        verificationNumber = Some("V123456")
      )

      when(mockService.updateMonthlyReturnItem(eqTo(requestBody)))
        .thenReturn(Future.successful(()))

      val req: FakeRequest[UpdateMonthlyReturnItemRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res = controller.updateMonthlyReturnItem()(req)

      status(res) mustBe NO_CONTENT
      contentAsString(res) mustBe ""

      verify(mockService).updateMonthlyReturnItem(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }

    "propagates UpstreamErrorResponse (status & message)" in new Setup {
      val requestBody = UpdateMonthlyReturnItemRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        itemResourceReference = 12345L,
        totalPayments = "100.00",
        costOfMaterials = "10.00",
        totalDeducted = "18.00",
        subcontractorName = "Some Subbie",
        verificationNumber = Some("V123456")
      )

      val err = UpstreamErrorResponse("formp failed", BAD_GATEWAY, BAD_GATEWAY)

      when(mockService.updateMonthlyReturnItem(eqTo(requestBody)))
        .thenReturn(Future.failed(err))

      val req: FakeRequest[UpdateMonthlyReturnItemRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res = controller.updateMonthlyReturnItem()(req)

      status(res) mustBe BAD_GATEWAY
      (contentAsJson(res) \ "message").as[String] must include("formp failed")

      verify(mockService).updateMonthlyReturnItem(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }

    "returns 409 when the monthly return item is not editable" in new Setup {
      val requestBody = UpdateMonthlyReturnItemRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        itemResourceReference = 12345L,
        totalPayments = "100.00",
        costOfMaterials = "10.00",
        totalDeducted = "18.00",
        subcontractorName = "Some Subbie",
        verificationNumber = Some("V123456")
      )

      when(mockService.updateMonthlyReturnItem(eqTo(requestBody)))
        .thenReturn(Future.failed(MonthlyReturnNotEditableException("not editable")))

      val req: FakeRequest[UpdateMonthlyReturnItemRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res = controller.updateMonthlyReturnItem()(req)

      status(res) mustBe CONFLICT
      (contentAsJson(res) \ "message").as[String] mustBe "Monthly return item not editable"

      verify(mockService).updateMonthlyReturnItem(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }

    "returns 409 with SCHEME_ALREADY_UPDATED code when the service fails with SchemeAlreadyUpdatedException" in new Setup {
      val requestBody = UpdateMonthlyReturnItemRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        itemResourceReference = 12345L,
        totalPayments = "100.00",
        costOfMaterials = "10.00",
        totalDeducted = "18.00",
        subcontractorName = "Some Subbie",
        verificationNumber = Some("V123456")
      )

      when(mockService.updateMonthlyReturnItem(eqTo(requestBody)))
        .thenReturn(Future.failed(SchemeAlreadyUpdatedException("scheme updated")))

      val req: FakeRequest[UpdateMonthlyReturnItemRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res = controller.updateMonthlyReturnItem()(req)

      status(res) mustBe CONFLICT
      (contentAsJson(res) \ "code").as[String] mustBe "SCHEME_ALREADY_UPDATED"
      (contentAsJson(res) \ "message").as[String] mustBe "Scheme already updated by another session"

      verify(mockService).updateMonthlyReturnItem(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }

    "returns 500 with generic message on unexpected exception" in new Setup {
      val requestBody = UpdateMonthlyReturnItemRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        itemResourceReference = 12345L,
        totalPayments = "100.00",
        costOfMaterials = "10.00",
        totalDeducted = "18.00",
        subcontractorName = "Some Subbie",
        verificationNumber = Some("V123456")
      )

      when(mockService.updateMonthlyReturnItem(eqTo(requestBody)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[UpdateMonthlyReturnItemRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/update")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res = controller.updateMonthlyReturnItem()(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      (contentAsJson(res) \ "message").as[String] mustBe "Unexpected error"

      verify(mockService).updateMonthlyReturnItem(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }
  }

  "MonthlyReturnController getSchemeEmail" - {

    "returns 200 with email when service succeeds" in new Setup {
      when(mockService.getSchemeEmail(eqTo("abc-123"))).thenReturn(Future.successful(Some("x@y.com")))

      val req: FakeRequest[InstanceIdRequest] =
        FakeRequest(POST, "/formp-proxy/scheme/email")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requests.InstanceIdRequest("abc-123"))
      val res: Future[Result]                 = controller.getSchemeEmail(req)

      status(res) mustBe OK
      (contentAsJson(res) \ "email").asOpt[String] mustBe Some("x@y.com")
      verify(mockService).getSchemeEmail(eqTo("abc-123"))
      verifyNoMoreInteractions(mockService)
    }

    "returns 200 with null when service returns None" in new Setup {
      when(mockService.getSchemeEmail(eqTo("abc-123"))).thenReturn(Future.successful(None))

      val req: FakeRequest[InstanceIdRequest] =
        FakeRequest(POST, "/formp-proxy/scheme/email")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requests.InstanceIdRequest("abc-123"))
      val res                                 = controller.getSchemeEmail(req)

      status(res) mustBe OK
      (contentAsJson(res) \ "email").toOption.flatMap(_.asOpt[String]) mustBe None
    }

    "propagates UpstreamErrorResponse" in new Setup {
      val err = UpstreamErrorResponse("formp failed", BAD_GATEWAY, BAD_GATEWAY)
      when(mockService.getSchemeEmail(eqTo("abc-123"))).thenReturn(Future.failed(err))

      val req: FakeRequest[InstanceIdRequest] =
        FakeRequest(POST, "/formp-proxy/scheme/email")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requests.InstanceIdRequest("abc-123"))
      val res                                 = controller.getSchemeEmail(req)

      status(res) mustBe BAD_GATEWAY
      (contentAsJson(res) \ "message").as[String] must include("formp failed")
    }
  }

  "MonthlyReturnController createMonthlyReturn" - {

    "returns 201 when service succeeds" in new Setup {
      val request = CreateMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2
      )

      when(mockService.createMonthlyReturn(eqTo(request)))
        .thenReturn(Future.successful(()))

      val req: FakeRequest[CreateMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/monthly-return/create")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.createMonthlyReturn(req)

      status(res) mustBe CREATED
      contentAsString(res) mustBe ""

      verify(mockService).createMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }

    "propagates UpstreamErrorResponse" in new Setup {
      val request = CreateMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2
      )
      val err     = UpstreamErrorResponse("formp failed", BAD_GATEWAY, BAD_GATEWAY)

      when(mockService.createMonthlyReturn(eqTo(request)))
        .thenReturn(Future.failed(err))

      val req: FakeRequest[CreateMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/monthly-return/create")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.createMonthlyReturn(req)

      status(res) mustBe BAD_GATEWAY
      (contentAsJson(res) \ "message").as[String] must include("formp failed")

      verify(mockService).createMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }

    "returns 409 Conflict when the monthly return already exists" in new Setup {
      val request = CreateMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2
      )

      when(mockService.createMonthlyReturn(eqTo(request)))
        .thenReturn(Future.failed(MonthlyReturnAlreadyExistsException("exists")))

      val req: FakeRequest[CreateMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/monthly-return/create")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.createMonthlyReturn(req)

      status(res) mustBe CONFLICT
      (contentAsJson(res) \ "message").as[String] mustBe "Monthly return already exists"
    }

    "returns 500 with generic message on unexpected exception" in new Setup {
      val request = CreateMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 2
      )

      when(mockService.createMonthlyReturn(eqTo(request)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[CreateMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/monthly-return/create")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(request)

      val res: Future[Result] = controller.createMonthlyReturn(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      (contentAsJson(res) \ "message").as[String] mustBe "Unexpected error"

      verify(mockService).createMonthlyReturn(eqTo(request))
      verifyNoMoreInteractions(mockService)
    }
  }

  "MonthlyReturnController retrieveUnsubmittedMonthlyReturns" - {

    "returns 200 with payload when service succeeds" in new Setup {
      val scheme = ContractorScheme(
        schemeId = 1,
        instanceId = "abc-123",
        taxOfficeNumber = "123",
        taxOfficeReference = "AB456",
        accountsOfficeReference = "123PA12345678"
      )

      val payload = UnsubmittedMonthlyReturns(
        scheme = scheme,
        monthlyReturn = Seq(mkReturn(11111L, 1))
      )

      when(mockService.getUnsubmittedMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.successful(payload))

      val req: FakeRequest[JsValue] =
        FakeRequest(POST, "/formp-proxy/monthly-return")
          .withHeaders(CONTENT_TYPE -> JSON, ACCEPT -> JSON, AUTHORIZATION -> "Token internal-auth")
          .withBody(Json.obj("instanceId" -> "abc-123"))

      val res: Future[Result] = controller.retrieveUnsubmittedMonthlyReturns(req)

      status(res) mustBe OK
      contentType(res) mustBe Some(JSON)
      contentAsJson(res) mustBe Json.toJson(payload)
    }

    "returns 400 when JSON body is missing" in new Setup {
      val req: FakeRequest[JsValue] =
        FakeRequest(POST, "/formp-proxy/monthly-return")
          .withHeaders(CONTENT_TYPE -> JSON, ACCEPT -> JSON, AUTHORIZATION -> "Token internal-auth")
          .withBody(Json.obj())

      val res: Future[Result] = controller.retrieveUnsubmittedMonthlyReturns(req)

      status(res) mustBe BAD_REQUEST
      (contentAsJson(res) \ "message").as[String] mustBe "Invalid JSON body"
    }

    "return 500 with generic message on unexpected exception" in new Setup {
      when(mockService.getUnsubmittedMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[JsValue] =
        FakeRequest(POST, "/formp-proxy/monthly-return")
          .withHeaders(CONTENT_TYPE -> JSON, ACCEPT -> JSON, AUTHORIZATION -> "Token internal-auth")
          .withBody(Json.obj("instanceId" -> "abc-123"))

      val res: Future[Result] = controller.retrieveUnsubmittedMonthlyReturns(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      (contentAsJson(res) \ "message").as[String] mustBe "Unexpected error"
    }
  }

  "MonthlyReturnController retrieveSubmittedMonthlyReturns" - {

    "returns 200 with payload when service succeeds" in new Setup {
      val scheme = ContractorScheme(
        schemeId = 1,
        instanceId = "abc-123",
        taxOfficeNumber = "123",
        taxOfficeReference = "AB456",
        accountsOfficeReference = "123PA12345678"
      )

      val payload = SubmittedMonthlyReturns(
        scheme = scheme,
        monthlyReturns = Seq(mkSubmittedReturn(11111L, 1)),
        submissions = Seq.empty
      )

      when(mockService.getSubmittedMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.successful(payload))

      val req: FakeRequest[JsValue] =
        FakeRequest(POST, "/cis/retrieve-submitted-monthly-returns")
          .withHeaders(CONTENT_TYPE -> JSON, ACCEPT -> JSON, AUTHORIZATION -> "Token internal-auth")
          .withBody(Json.obj("instanceId" -> "abc-123"))

      val res: Future[Result] = controller.retrieveSubmittedMonthlyReturns(req)

      status(res) mustBe OK
      contentType(res) mustBe Some(JSON)
      contentAsJson(res) mustBe Json.toJson(payload)

      verify(mockService).getSubmittedMonthlyReturns(eqTo("abc-123"))
    }

    "returns 400 when JSON body is missing" in new Setup {
      val req: FakeRequest[JsValue] =
        FakeRequest(POST, "/cis/retrieve-submitted-monthly-returns")
          .withHeaders(CONTENT_TYPE -> JSON, ACCEPT -> JSON, AUTHORIZATION -> "Token internal-auth")
          .withBody(Json.obj())

      val res: Future[Result] = controller.retrieveSubmittedMonthlyReturns(req)

      status(res) mustBe BAD_REQUEST
      (contentAsJson(res) \ "message").as[String] mustBe "Invalid JSON body"
    }

    "return 500 with generic message on unexpected exception" in new Setup {
      when(mockService.getSubmittedMonthlyReturns(eqTo("abc-123")))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[JsValue] =
        FakeRequest(POST, "/cis/retrieve-submitted-monthly-returns")
          .withHeaders(CONTENT_TYPE -> JSON, ACCEPT -> JSON, AUTHORIZATION -> "Token internal-auth")
          .withBody(Json.obj("instanceId" -> "abc-123"))

      val res: Future[Result] = controller.retrieveSubmittedMonthlyReturns(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      (contentAsJson(res) \ "message").as[String] mustBe "Unexpected error"
    }
  }

  "getMonthlyReturnForEdit" - {

    "returns 200 with json payload when service succeeds" in new Setup {
      val requestBody = GetMonthlyReturnForEditRequest("abc-123", 2025, 1)

      val payload = GetMonthlyReturnForEditResponse(
        scheme = Seq.empty,
        monthlyReturn = Seq.empty,
        subcontractors = Seq.empty,
        monthlyReturnItems = Seq.empty,
        submission = Seq.empty
      )

      when(mockService.getMonthlyReturnForEdit(eqTo(requestBody)))
        .thenReturn(Future.successful(payload))

      val request = makeJsonRequest(Json.toJson(requestBody))
      val result  = controller.getMonthlyReturnForEdit(request)

      status(result) mustBe OK
      contentAsJson(result) mustBe Json.toJson(payload)
      verify(mockService).getMonthlyReturnForEdit(eqTo(requestBody))
    }

    "returns 404 when the monthly return does not exist" in new Setup {
      val requestBody = GetMonthlyReturnForEditRequest("abc-123", 2025, 1)

      when(mockService.getMonthlyReturnForEdit(eqTo(requestBody)))
        .thenReturn(Future.failed(MonthlyReturnNotFoundException("no data")))

      val request = makeJsonRequest(Json.toJson(requestBody))
      val result  = controller.getMonthlyReturnForEdit(request)

      status(result) mustBe NOT_FOUND
      contentAsJson(result) mustBe Json.obj("message" -> "Monthly return not found")
    }

    "returns 500 with Unexpected error when service fails with NonFatal" in new Setup {
      val requestBody = GetMonthlyReturnForEditRequest("abc-123", 2025, 1)

      when(mockService.getMonthlyReturnForEdit(eqTo(requestBody)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val request = makeJsonRequest(Json.toJson(requestBody))
      val result  = controller.getMonthlyReturnForEdit(request)

      status(result) mustBe INTERNAL_SERVER_ERROR
      contentAsJson(result) mustBe Json.obj("message" -> "Unexpected error")
      verify(mockService).getMonthlyReturnForEdit(eqTo(requestBody))
    }
  }

  "getMonthlyReturnComplete" - {

    "returns 200 with json payload when service succeeds" in new Setup {
      val requestBody = GetMonthlyReturnCompleteRequest("abc-123", 2025, 1, "N")

      val payload = GetMonthlyReturnCompleteResponse(
        scheme = Seq.empty,
        monthlyReturn = Seq.empty,
        subcontractors = Seq.empty,
        monthlyReturnItems = Seq.empty,
        submission = Seq.empty
      )

      when(mockService.getMonthlyReturnComplete(eqTo(requestBody)))
        .thenReturn(Future.successful(payload))

      val request = makeJsonRequest(Json.toJson(requestBody))
      val result  = controller.getMonthlyReturnComplete(request)

      status(result) mustBe OK
      contentAsJson(result) mustBe Json.toJson(payload)
      verify(mockService).getMonthlyReturnComplete(eqTo(requestBody))
    }

    "returns 500 with Unexpected error when service fails with NonFatal" in new Setup {
      val requestBody = GetMonthlyReturnCompleteRequest("abc-123", 2025, 1, "N")

      when(mockService.getMonthlyReturnComplete(eqTo(requestBody)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val request = makeJsonRequest(Json.toJson(requestBody))
      val result  = controller.getMonthlyReturnComplete(request)

      status(result) mustBe INTERNAL_SERVER_ERROR
      contentAsJson(result) mustBe Json.obj("message" -> "Unexpected error")
      verify(mockService).getMonthlyReturnComplete(eqTo(requestBody))
    }
  }

  "MonthlyReturnController syncMonthlyReturnItems" - {

    "returns 204 NoContent when service succeeds" in new Setup {
      val requestBody = SyncMonthlyReturnItemsRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        createResourceReferences = Seq(5L, 6L),
        deleteResourceReferences = Seq(1L, 2L)
      )

      when(mockService.syncMonthlyReturnItems(eqTo(requestBody)))
        .thenReturn(Future.successful(()))

      val req: FakeRequest[SyncMonthlyReturnItemsRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/sync")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res: Future[Result] = controller.syncMonthlyReturnItems(req)

      status(res) mustBe NO_CONTENT
      contentAsString(res) mustBe ""

      verify(mockService).syncMonthlyReturnItems(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }

    "returns 500 with generic message on unexpected exception" in new Setup {
      val requestBody = SyncMonthlyReturnItemsRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        createResourceReferences = Seq(5L),
        deleteResourceReferences = Seq.empty
      )

      when(mockService.syncMonthlyReturnItems(eqTo(requestBody)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[SyncMonthlyReturnItemsRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/sync")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res: Future[Result] = controller.syncMonthlyReturnItems(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      contentAsJson(res) mustBe Json.obj("message" -> "Unexpected error")

      verify(mockService).syncMonthlyReturnItems(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }
  }

  "MonthlyReturnController deleteMonthlyReturnItem" - {

    "returns 204 NoContent when service succeeds" in new Setup {
      val requestBody = DeleteMonthlyReturnItemRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        resourceReference = 12345L
      )

      when(mockService.deleteMonthlyReturnItem(eqTo(requestBody)))
        .thenReturn(Future.successful(()))

      val req: FakeRequest[DeleteMonthlyReturnItemRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/delete")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res: Future[Result] = controller.deleteMonthlyReturnItem(req)

      status(res) mustBe NO_CONTENT
      contentAsString(res) mustBe ""

      verify(mockService).deleteMonthlyReturnItem(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }

    "returns 500 with generic message on unexpected exception" in new Setup {
      val requestBody = DeleteMonthlyReturnItemRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N",
        resourceReference = 12345L
      )

      when(mockService.deleteMonthlyReturnItem(eqTo(requestBody)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[DeleteMonthlyReturnItemRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-return-item/delete")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res: Future[Result] = controller.deleteMonthlyReturnItem(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      contentAsJson(res) mustBe Json.obj("message" -> "Unexpected error")

      verify(mockService).deleteMonthlyReturnItem(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }
  }

  "MonthlyReturnController deleteUnsubmittedMonthlyReturn" - {

    "returns 204 NoContent when service succeeds" in new Setup {
      val requestBody = DeleteUnsubmittedMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N"
      )

      when(mockService.deleteUnsubmittedMonthlyReturn(eqTo(requestBody)))
        .thenReturn(Future.successful(()))

      val req: FakeRequest[DeleteUnsubmittedMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-returns/unsubmitted/delete")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res: Future[Result] = controller.deleteUnsubmittedMonthlyReturn(req)

      status(res) mustBe NO_CONTENT
      contentAsString(res) mustBe ""

      verify(mockService).deleteUnsubmittedMonthlyReturn(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }

    "returns 500 with generic message on unexpected exception" in new Setup {
      val requestBody = DeleteUnsubmittedMonthlyReturnRequest(
        instanceId = "abc-123",
        taxYear = 2025,
        taxMonth = 1,
        amendment = "N"
      )

      when(mockService.deleteUnsubmittedMonthlyReturn(eqTo(requestBody)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val req: FakeRequest[DeleteUnsubmittedMonthlyReturnRequest] =
        FakeRequest(POST, "/formp-proxy/cis/monthly-returns/unsubmitted/delete")
          .withHeaders(AUTHORIZATION -> "Token internal-auth")
          .withBody(requestBody)

      val res: Future[Result] = controller.deleteUnsubmittedMonthlyReturn(req)

      status(res) mustBe INTERNAL_SERVER_ERROR
      contentAsJson(res) mustBe Json.obj("message" -> "Unexpected error")

      verify(mockService).deleteUnsubmittedMonthlyReturn(eqTo(requestBody))
      verifyNoMoreInteractions(mockService)
    }
  }

  "MonthlyReturnController retrieveSubmittedMonthlyReturnsData" - {

    "returns 200 with json payload when service succeeds" in new Setup {
      val requestBody = GetSubmittedMonthlyReturnsDataRequest("abc-123", 2025, 1, "Y")

      val payload = GetSubmittedMonthlyReturnsDataResponse(
        scheme = ContractorScheme(
          schemeId = 100,
          instanceId = "abc-123",
          accountsOfficeReference = "accountsOfficeReference",
          taxOfficeNumber = "taxOfficeNumber",
          taxOfficeReference = "taxOfficeReference"
        ),
        monthlyReturn = Seq.empty,
        monthlyReturnItems = Seq.empty,
        submission = Seq.empty
      )

      when(mockService.getSubmittedMonthlyReturnsData(eqTo(requestBody)))
        .thenReturn(Future.successful(payload))

      val request: FakeRequest[JsValue] = makeJsonRequest(Json.toJson(requestBody))
      val result: Future[Result]        = controller.retrieveSubmittedMonthlyReturnsData(request)

      status(result) mustBe OK
      contentAsJson(result) mustBe Json.toJson(payload)
      verify(mockService).getSubmittedMonthlyReturnsData(eqTo(requestBody))
    }

    "returns 500 with Unexpected error when service fails with NonFatal" in new Setup {
      val requestBody = GetSubmittedMonthlyReturnsDataRequest("abc-123", 2025, 1, "Y")

      when(mockService.getSubmittedMonthlyReturnsData(eqTo(requestBody)))
        .thenReturn(Future.failed(new RuntimeException("boom")))

      val request: FakeRequest[JsValue] = makeJsonRequest(Json.toJson(requestBody))
      val result: Future[Result]        = controller.retrieveSubmittedMonthlyReturnsData(request)

      status(result) mustBe INTERNAL_SERVER_ERROR
      contentAsJson(result) mustBe Json.obj("message" -> "Unexpected error")
      verify(mockService).getSubmittedMonthlyReturnsData(eqTo(requestBody))
    }
  }

  private trait Setup {
    implicit val ec: ExecutionContext    = scala.concurrent.ExecutionContext.global
    private val cc: ControllerComponents = stubControllerComponents()
    private val parsers: PlayBodyParsers = cc.parsers

    val mockService: MonthlyReturnService = mock[MonthlyReturnService]

    private val resource                             = Resource.from("formp-proxy", "formp-proxy/cis/monthly-returns")
    val readMonthlyReturns: Predicate.Permission     = Predicate.Permission(resource, IAAction("READ"))
    val writeMonthlyReturns: Predicate.Permission    = Predicate.Permission(resource, IAAction("WRITE"))
    val deleteMonthlyReturns: Predicate.Permission   = Predicate.Permission(resource, IAAction("DELETE"))
    val internalAuth: StubBehaviour                  = mock[StubBehaviour]
    val backendAuth: BackendAuthComponents           = BackendAuthComponentsStub(internalAuth)(cc, ec)
    val mockAuthConnector: AuthConnector             = mock[AuthConnector]
    val authOrInternalAuth: AuthOrInternalAuthAction =
      new AuthOrInternalAuthAction(mockAuthConnector, backendAuth, new BodyParsers.Default(parsers))

    when(internalAuth.stubAuth(Some(readMonthlyReturns), Retrieval.EmptyRetrieval)).thenReturn(Future.unit)
    when(internalAuth.stubAuth(Some(writeMonthlyReturns), Retrieval.EmptyRetrieval)).thenReturn(Future.unit)
    when(internalAuth.stubAuth(Some(deleteMonthlyReturns), Retrieval.EmptyRetrieval)).thenReturn(Future.unit)

    val controller = new MonthlyReturnController(authOrInternalAuth, mockService, cc)

    def makeJsonRequest(body: JsValue) =
      FakeRequest(POST, "/formp-proxy/monthly-returns")
        .withHeaders(CONTENT_TYPE -> JSON, ACCEPT -> JSON, AUTHORIZATION -> "Token internal-auth")
        .withBody(body)

    def mkReturn(id: Long, month: Int, year: Int = 2025): MonthlyReturn =
      MonthlyReturn(
        monthlyReturnId = id,
        taxYear = year,
        taxMonth = month,
        nilReturnIndicator = Some("N"),
        decEmpStatusConsidered = Some("Y"),
        decAllSubsVerified = Some("Y"),
        decInformationCorrect = Some("Y"),
        decNoMoreSubPayments = Some("N"),
        decNilReturnNoPayments = Some("N"),
        status = Some("SUBMITTED"),
        lastUpdate = Some(LocalDateTime.parse("2025-01-01T00:00:00")),
        amendment = Some("N"),
        supersededBy = None
      )

    def mkSubmittedReturn(id: Long, month: Int, year: Int = 2025): SubmittedMonthlyReturn =
      SubmittedMonthlyReturn(
        monthlyReturnId = id,
        taxYear = year,
        taxMonth = month,
        nilReturnIndicator = Some("N"),
        decEmpStatusConsidered = Some("Y"),
        decAllSubsVerified = Some("Y"),
        decInformationCorrect = Some("Y"),
        decNoMoreSubPayments = Some("N"),
        decNilReturnNoPayments = Some("N"),
        status = Some("SUBMITTED"),
        lastUpdate = Some(LocalDateTime.parse("2025-01-01T00:00:00")),
        amendment = Some("N"),
        supersededBy = None,
        amendmentStatus = None,
        monthlyReturnItems = None
      )

    val nonEmptyWrapper: UserMonthlyReturns =
      UserMonthlyReturns(Seq(mkReturn(66666L, 1), mkReturn(66667L, 7)))
  }
}
